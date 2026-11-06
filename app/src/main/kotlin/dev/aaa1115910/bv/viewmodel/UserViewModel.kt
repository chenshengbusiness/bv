package dev.aaa1115910.bv.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.aaa1115910.biliapi.http.entity.AuthFailureException
import dev.aaa1115910.biliapi.http.entity.user.MyInfoData
import dev.aaa1115910.bv.BVApp
import dev.aaa1115910.bv.R
import dev.aaa1115910.bv.repository.UserRepository
import dev.aaa1115910.bv.util.fInfo
import dev.aaa1115910.bv.util.toast
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.annotation.KoinViewModel

@KoinViewModel
class UserViewModel(
    private val userRepository: UserRepository
) : ViewModel() {
    private val logger = KotlinLogging.logger { }
    val isLogin get() = userRepository.isLogin
    val username get() = userRepository.username
    val face get() = userRepository.avatar

    private var observedUserInfo: MyInfoData? by mutableStateOf(
        userRepository.userInfo.value, referentialEqualityPolicy()
    )
    val responseData: MyInfoData?
        get() = observedUserInfo?.takeIf {
            // Clear immediately on account/session changes, even before the collector resumes.
            userRepository.isLogin && it.mid == userRepository.uid && it === userRepository.userInfo.value
        }

    init {
        viewModelScope.launch {
            userRepository.userInfo.collect { observedUserInfo = it }
        }
    }

    fun updateUserInfo(forceUpdate: Boolean = false) {
        if (!userRepository.isLogin) {
            clearUserInfo()
            return
        }
        logger.fInfo { "Update user info" }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                userRepository.reloadAvatar()
                // The repository owns freshness, single flight, persistence and auth invalidation.
                userRepository.refreshUserInfo(forceUpdate)
            } catch (error: CancellationException) {
                throw error
            } catch (_: AuthFailureException) {
                withContext(Dispatchers.Main) {
                    BVApp.context.getString(R.string.exception_auth_failure).toast(BVApp.context)
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    "获取用户信息失败，请稍后重试".toast(BVApp.context)
                }
            }
        }
    }

    fun logout() {
        viewModelScope.launch(Dispatchers.IO) {
            userRepository.logout()
        }
    }

    fun clearUserInfo() {
        observedUserInfo = null
    }
}