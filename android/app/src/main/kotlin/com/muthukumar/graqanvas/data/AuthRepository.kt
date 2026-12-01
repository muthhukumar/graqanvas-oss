package com.muthukumar.graqanvas.data

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

/** Email/password sign-in. The signed-in user's uid scopes every Firestore path. */
class AuthRepository(private val auth: FirebaseAuth = FirebaseAuth.getInstance()) {
    val currentUser: FirebaseUser? get() = auth.currentUser

    val user: Flow<FirebaseUser?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { trySend(it.currentUser) }
        auth.addAuthStateListener(listener)
        awaitClose { auth.removeAuthStateListener(listener) }
    }

    /** Signs in, or creates the account when [create] is true. Returns an error message or null. */
    suspend fun submit(email: String, password: String, create: Boolean): String? = try {
        if (create) auth.createUserWithEmailAndPassword(email.trim(), password).await()
        else auth.signInWithEmailAndPassword(email.trim(), password).await()
        null
    } catch (e: FirebaseAuthException) {
        when (e.errorCode) {
            "ERROR_INVALID_EMAIL" -> "That email doesn't look right."
            "ERROR_WEAK_PASSWORD" -> "Use at least 6 characters."
            "ERROR_EMAIL_ALREADY_IN_USE" -> "There's already an account with that email. Sign in instead."
            "ERROR_INVALID_CREDENTIAL", "ERROR_WRONG_PASSWORD", "ERROR_USER_NOT_FOUND" -> "Email or password is wrong."
            "ERROR_OPERATION_NOT_ALLOWED" -> "Email sign-in isn't enabled for this Firebase project yet."
            else -> e.localizedMessage ?: "Couldn't sign in."
        }
    } catch (e: Exception) {
        e.localizedMessage ?: "Couldn't reach the server. Check your connection."
    }

    fun signOut() = auth.signOut()
}
