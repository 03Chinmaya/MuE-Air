package com.mue.feature.auth

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mue.core.auth.AuthRepository
import com.mue.core.auth.MergeStatus
import com.mue.core.auth.MergeWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class AuthMode { SIGN_IN, SIGN_UP }

data class MergeState(
    val inProgress: Boolean = false,
    val failed: Boolean = false
)

data class AuthUiState(
    val mode: AuthMode = AuthMode.SIGN_IN,
    val email: String = "",
    val password: String = "",
    val displayName: String = "",
    val isLoading: Boolean = false,
    val error: String? = null,
    val isAuthenticated: Boolean = false
)

@HiltViewModel
class AuthViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(AuthUiState())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    private val _mergeState = MutableStateFlow(MergeState())
    val mergeState: StateFlow<MergeState> = _mergeState.asStateFlow()

    init {
        viewModelScope.launch {
            MergeWorker.observeStatus(context).collect { status ->
                _mergeState.value = when (status) {
                    MergeStatus.IN_PROGRESS -> MergeState(inProgress = true, failed = false)
                    MergeStatus.FAILED -> MergeState(inProgress = false, failed = true)
                    MergeStatus.SUCCEEDED,
                    MergeStatus.IDLE -> MergeState(inProgress = false, failed = false)
                }
            }
        }
    }

    fun retryMerge() {
        _mergeState.value = MergeState(inProgress = true, failed = false)
        MergeWorker.enqueue(context)
    }

    fun updateEmail(email: String) {
        _uiState.update { it.copy(email = email, error = null) }
    }

    fun updatePassword(password: String) {
        _uiState.update { it.copy(password = password, error = null) }
    }

    fun updateDisplayName(displayName: String) {
        _uiState.update { it.copy(displayName = displayName, error = null) }
    }

    fun switchMode(mode: AuthMode) {
        _uiState.update { it.copy(mode = mode, error = null) }
    }

    fun signIn() {
        val current = _uiState.value
        val email = current.email.trim()
        val password = current.password
        if (email.isBlank() || password.length < 6) {
            _uiState.update { it.copy(error = "Enter a valid email and password (min 6 chars)") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                authRepository.login(email, password)
                _uiState.update { it.copy(isLoading = false, isAuthenticated = true) }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, error = e.message ?: "Sign in failed")
                }
            }
        }
    }

    fun signUp() {
        val current = _uiState.value
        val name = current.displayName.trim()
        val email = current.email.trim()
        val password = current.password
        if (name.isBlank() || email.isBlank() || password.length < 6) {
            _uiState.update { it.copy(error = "Enter display name, email, and password (min 6 chars)") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                authRepository.register(email, password, name)
                _uiState.update { it.copy(isLoading = false, isAuthenticated = true) }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, error = e.message ?: "Sign up failed")
                }
            }
        }
    }

    fun continueAsGuest() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                authRepository.ensureGuestSession()
                _uiState.update { it.copy(isLoading = false, isAuthenticated = true) }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, error = e.message ?: "Guest setup failed")
                }
            }
        }
    }
}
