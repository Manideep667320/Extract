package com.extract.whatsappcollector.auth

import android.content.Context
import android.content.MutableContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.UserProfileChangeRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await

sealed interface AuthState {
    data object NotConfigured : AuthState
    data object SignedOut : AuthState
    data class SignedIn(
        val uid: String,
        val email: String?,
        val displayName: String?
    ) : AuthState
}

interface AuthTokenProvider {
    val authState: StateFlow<AuthState>
    suspend fun getFreshIdToken(forceRefresh: Boolean = false): String?
    suspend fun signInWithGoogle(activityContext: Context): Result<AuthState.SignedIn>
    suspend fun signInWithEmail(email: String, password: String): Result<AuthState.SignedIn> =
        Result.failure(UnsupportedOperationException("Email sign-in not supported"))
    suspend fun signUpWithEmail(displayName: String, email: String, password: String): Result<AuthState.SignedIn> =
        Result.failure(UnsupportedOperationException("Email sign-up not supported"))
    suspend fun sendPasswordReset(email: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Password reset not supported"))
    suspend fun signOut(context: Context)
    fun refreshAuthState()
}

class FirebaseAuthManager(private val appContext: Context) : AuthTokenProvider {

    private val _authState = MutableStateFlow(computeInitialState())
    override val authState: StateFlow<AuthState> = _authState.asStateFlow()

    private fun isFirebaseInitialized(): Boolean {
        return try {
            FirebaseApp.getApps(appContext).isNotEmpty()
        } catch (_: Throwable) {
            false
        }
    }

    private fun computeInitialState(): AuthState {
        if (!isFirebaseInitialized()) return AuthState.NotConfigured
        val user = FirebaseAuth.getInstance().currentUser ?: return AuthState.SignedOut
        return user.toSignedInState()
    }

    override fun refreshAuthState() {
        _authState.value = computeInitialState()
    }

    override suspend fun getFreshIdToken(forceRefresh: Boolean): String? {
        if (!isFirebaseInitialized()) return null
        val user = FirebaseAuth.getInstance().currentUser ?: return null
        return try {
            user.getIdToken(forceRefresh).await()?.token
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun signInWithGoogle(activityContext: Context): Result<AuthState.SignedIn> {
        if (!isFirebaseInitialized()) {
            return Result.failure(
                IllegalStateException("Firebase is not configured. Place google-services.json inside app/ and rebuild.")
            )
        }

        val webClientIdRes = appContext.resources.getIdentifier(
            "default_web_client_id",
            "string",
            appContext.packageName
        )
        if (webClientIdRes == 0) {
            return Result.failure(
                IllegalStateException("Missing default_web_client_id. Verify Google Sign-In is enabled in Firebase Console and re-download google-services.json.")
            )
        }
        val webClientId = appContext.getString(webClientIdRes)
        val credentialContext = MutableContextWrapper(activityContext)
        val credentialManager = CredentialManager.create(credentialContext)

        // Primary flow: explicit button-triggered Google Sign-In sheet (handles Android 14+ & no-cached-account cleanly)
        val signInWithGoogleRequest = GetCredentialRequest.Builder()
            .addCredentialOption(GetSignInWithGoogleOption.Builder(webClientId).build())
            .build()

        val credentialResponse = try {
            credentialManager.getCredential(
                context = credentialContext,
                request = signInWithGoogleRequest
            )
        } catch (cancelled: GetCredentialCancellationException) {
            return Result.failure(IllegalStateException(describeCredentialFailure(cancelled)))
        } catch (primaryErr: GetCredentialException) {
            Log.w(TAG, "GetSignInWithGoogleOption failed (${primaryErr::class.simpleName}: ${primaryErr.message}); trying GetGoogleIdOption fallback.")
            // Fallback flow: Credential Manager bottom sheet for all accounts on device
            val fallbackRequest = GetCredentialRequest.Builder()
                .addCredentialOption(
                    GetGoogleIdOption.Builder()
                        .setFilterByAuthorizedAccounts(false)
                        .setServerClientId(webClientId)
                        .setAutoSelectEnabled(false)
                        .build()
                )
                .build()
            try {
                credentialManager.getCredential(
                    context = credentialContext,
                    request = fallbackRequest
                )
            } catch (fallbackErr: GetCredentialException) {
                return Result.failure(IllegalStateException(describeCredentialFailure(fallbackErr, primaryErr)))
            } catch (fallbackErr: Exception) {
                return Result.failure(
                    IllegalStateException(fallbackErr.message ?: "Google Sign-In failed unexpectedly.")
                )
            }
        } catch (e: Exception) {
            return Result.failure(IllegalStateException(e.message ?: "Google Sign-In failed."))
        }

        return try {
            val credential = credentialResponse.credential
            if (credential !is CustomCredential ||
                credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                return Result.failure(IllegalStateException("Unsupported credential type returned."))
            }

            val googleCred = GoogleIdTokenCredential.createFrom(credential.data)
            val firebaseCred = GoogleAuthProvider.getCredential(googleCred.idToken, null)
            val authResult = FirebaseAuth.getInstance().signInWithCredential(firebaseCred).await()
            val fbUser = authResult.user
                ?: return Result.failure(IllegalStateException("Firebase authentication did not return a user."))

            val signedIn = fbUser.toSignedInState()
            _authState.value = signedIn
            Result.success(signedIn)
        } catch (e: GoogleIdTokenParsingException) {
            Result.failure(IllegalStateException("Invalid Google ID token received: ${e.message ?: "parse error"}"))
        } catch (e: Exception) {
            Result.failure(IllegalStateException(describeFirebaseAuthError(e)))
        }
    }

    override suspend fun signInWithEmail(email: String, password: String): Result<AuthState.SignedIn> {
        if (!isFirebaseInitialized()) {
            return Result.failure(IllegalStateException("Firebase is not configured yet."))
        }
        val cleanEmail = email.trim()
        if (cleanEmail.isBlank() || password.isBlank()) {
            return Result.failure(IllegalArgumentException("Email and password are required."))
        }
        return try {
            val authResult = FirebaseAuth.getInstance()
                .signInWithEmailAndPassword(cleanEmail, password)
                .await()
            val fbUser = authResult.user
                ?: return Result.failure(IllegalStateException("Sign-in succeeded but no user was returned."))
            val signedIn = fbUser.toSignedInState()
            _authState.value = signedIn
            Result.success(signedIn)
        } catch (e: Exception) {
            Result.failure(IllegalStateException(describeFirebaseAuthError(e)))
        }
    }

    override suspend fun signUpWithEmail(
        displayName: String,
        email: String,
        password: String
    ): Result<AuthState.SignedIn> {
        if (!isFirebaseInitialized()) {
            return Result.failure(IllegalStateException("Firebase is not configured yet."))
        }
        val cleanEmail = email.trim()
        val cleanName = displayName.trim()
        if (cleanEmail.isBlank() || password.length < 6) {
            return Result.failure(
                IllegalArgumentException("Enter a valid email and a password of at least 6 characters.")
            )
        }
        return try {
            val auth = FirebaseAuth.getInstance()
            val authResult = auth.createUserWithEmailAndPassword(cleanEmail, password).await()
            val fbUser = authResult.user
                ?: return Result.failure(IllegalStateException("Sign-up succeeded but no user was returned."))
            if (cleanName.isNotBlank()) {
                runCatching {
                    fbUser.updateProfile(
                        UserProfileChangeRequest.Builder()
                            .setDisplayName(cleanName)
                            .build()
                    ).await()
                    fbUser.reload().await()
                }
            }
            val signedIn = (auth.currentUser ?: fbUser).toSignedInState().let { state ->
                if (state.displayName.isNullOrBlank() && cleanName.isNotBlank()) {
                    state.copy(displayName = cleanName)
                } else {
                    state
                }
            }
            _authState.value = signedIn
            Result.success(signedIn)
        } catch (e: Exception) {
            Result.failure(IllegalStateException(describeFirebaseAuthError(e)))
        }
    }

    override suspend fun sendPasswordReset(email: String): Result<Unit> {
        if (!isFirebaseInitialized()) {
            return Result.failure(IllegalStateException("Firebase is not configured yet."))
        }
        val cleanEmail = email.trim()
        if (cleanEmail.isBlank()) {
            return Result.failure(IllegalArgumentException("Enter your email address first."))
        }
        return try {
            FirebaseAuth.getInstance().sendPasswordResetEmail(cleanEmail).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(IllegalStateException(describeFirebaseAuthError(e)))
        }
    }

    override suspend fun signOut(context: Context) {
        if (isFirebaseInitialized()) {
            FirebaseAuth.getInstance().signOut()
        }
        try {
            CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
        } catch (_: Exception) {
        }
        refreshAuthState()
    }

    private fun FirebaseUser.toSignedInState(): AuthState.SignedIn = AuthState.SignedIn(
        uid = uid,
        email = email,
        displayName = displayName
    )

    private fun describeCredentialFailure(
        err: GetCredentialException,
        primaryErr: GetCredentialException? = null
    ): String {
        val rawMsg = (err.message ?: primaryErr?.message).orEmpty()
        return when (err) {
            is GetCredentialCancellationException ->
                "Google Sign-In was cancelled. If no Google chooser appeared, verify your app's debug SHA-1 fingerprint is registered in Firebase Console."
            is NoCredentialException ->
                "No Google credential found. Ensure a Google account is signed in on the phone and add your debug SHA-1 to Firebase Console -> Project Settings -> Android app."
            is GetCredentialProviderConfigurationException ->
                "Google Play Services Credential Manager is unavailable or outdated on this phone."
            is GetCredentialUnsupportedException ->
                "Credential Manager is unsupported on this device."
            else -> {
                if (rawMsg.contains("10") || rawMsg.contains("16") || rawMsg.contains("developer", ignoreCase = true)) {
                    "Google Sign-In configuration error ($rawMsg). Add your debug keystore SHA-1 to Firebase Console and re-download google-services.json."
                } else {
                    rawMsg.ifBlank { "Google Sign-In failed (${err::class.simpleName})." }
                }
            }
        }
    }

    private fun describeFirebaseAuthError(err: Exception): String {
        if (err is FirebaseAuthException) {
            return when (err.errorCode) {
                "ERROR_OPERATION_NOT_ALLOWED" ->
                    "This sign-in method is not enabled in Firebase Console -> Authentication -> Sign-in method."
                "ERROR_EMAIL_ALREADY_IN_USE" ->
                    "An account with this email already exists. Try signing in instead."
                "ERROR_INVALID_EMAIL" ->
                    "Please enter a valid email address."
                "ERROR_WRONG_PASSWORD", "ERROR_INVALID_CREDENTIAL" ->
                    "Incorrect email or password."
                "ERROR_USER_NOT_FOUND" ->
                    "No account found for this email. Create an account first."
                "ERROR_WEAK_PASSWORD" ->
                    "Password is too weak. Use at least 6 characters."
                "ERROR_TOO_MANY_REQUESTS" ->
                    "Too many attempts. Please wait a moment and try again."
                "ERROR_NETWORK_REQUEST_FAILED" ->
                    "Network error. Check your internet connection."
                else -> err.localizedMessage ?: "Authentication failed (${err.errorCode})."
            }
        }
        return err.localizedMessage ?: "Authentication failed."
    }

    companion object {
        private const val TAG = "FirebaseAuthManager"
    }
}
