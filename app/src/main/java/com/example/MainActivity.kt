package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.alarm.SessionAlarmScheduler
import com.example.auth.AuthScreen
import com.example.auth.attemptAutoSignIn
import com.example.auth.signOut
import com.example.data.remote.TutorRepository
import com.example.ui.TutorSyncApp
import com.example.ui.theme.TutorSyncTheme
import com.example.viewmodel.TutorViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            TutorSyncTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    val context = LocalContext.current
                    val credentialManager = remember { CredentialManager.create(context) }
                    val coroutineScope = rememberCoroutineScope()
                    val currentUser by remember { Firebase.auth.authStateFlow() }
                        .collectAsStateWithLifecycle(initialValue = Firebase.auth.currentUser)

                    val user = currentUser
                    if (user == null) {
                        AuthScreen(onAuthSuccess = {})
                    } else {
                        key(user.uid) {
                            val repository = remember(user.uid) { TutorRepository(context.applicationContext) }
                            val alarmScheduler = remember { SessionAlarmScheduler(context.applicationContext) }
                            val viewModel: TutorViewModel = viewModel(
                                key = user.uid,
                                factory = viewModelFactory {
                                    initializer {
                                        TutorViewModel(
                                            repository = repository,
                                            alarmScheduler = alarmScheduler,
                                            currentUserId = user.uid,
                                            userDisplayName = user.displayName ?: user.email ?: "TutorSync Member"
                                        )
                                    }
                                }
                            )
                            TutorSyncApp(
                                viewModel = viewModel,
                                onSignOut = {
                                    signOut(
                                        credentialManager = credentialManager,
                                        scope = coroutineScope
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun FirebaseAuth.authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
    val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
        trySend(firebaseAuth.currentUser)
    }
    addAuthStateListener(listener)
    awaitClose { removeAuthStateListener(listener) }
}
