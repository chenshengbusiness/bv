package dev.aaa1115910.bv.repository

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.aaa1115910.biliapi.http.BiliHttpApi
import dev.aaa1115910.biliapi.http.entity.AuthFailureException
import dev.aaa1115910.biliapi.http.entity.user.MyInfoData
import dev.aaa1115910.biliapi.repositories.AuthRepository
import dev.aaa1115910.bv.BVApp
import dev.aaa1115910.bv.BuildConfig
import dev.aaa1115910.bv.dao.AppDatabase
import dev.aaa1115910.bv.entity.AuthData
import dev.aaa1115910.bv.entity.db.UserDB
import dev.aaa1115910.bv.util.Prefs
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.annotation.Single
import java.util.Date

@Single
class UserRepository(
    private val authRepository: AuthRepository,
    private val db: AppDatabase = BVApp.getAppDatabase()
) {
    companion object {
        private val logger = KotlinLogging.logger { }
    }

    var isLogin by mutableStateOf(Prefs.isLogin)
    var uid by mutableLongStateOf(Prefs.uid)
    var uidCkMd5 by mutableStateOf(Prefs.uidCkMd5)
    var sid by mutableStateOf(Prefs.sid)
    var sessData by mutableStateOf(Prefs.sessData)
    var biliJct by mutableStateOf(Prefs.biliJct)
    var expiredDate by mutableStateOf(Prefs.tokenExpiredData)
    var accessToken by mutableStateOf(Prefs.accessToken)
    var refreshToken by mutableStateOf(Prefs.refreshToken)
    var username by mutableStateOf("")
    var avatar by mutableStateOf("")

    private val sessionMutex = Mutex()
    private val infoCache = AccountInfoCache<MyInfoData>(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        uidOf = { it.mid },
        expiresAt = { it.vip.dueDate }
    )
    private var accountSession = infoCache.activate(if (isLogin) uid else 0)
    private var persistedInfo: MyInfoData? = null
    val userInfo: StateFlow<MyInfoData?> = infoCache.values

    // Membership is descriptive only: it does not imply a video's charging/purchase entitlement.
    val isVip: Boolean
        get() = userInfo.value?.vip?.let {
            isActiveMembership(it.type, it.status, it.dueDate, System.currentTimeMillis())
        } ?: false

    private fun reloadFromPrefs() {
        uid = Prefs.uid
        uidCkMd5 = Prefs.uidCkMd5
        sid = Prefs.sid
        sessData = Prefs.sessData
        biliJct = Prefs.biliJct
        isLogin = Prefs.isLogin
        expiredDate = Prefs.tokenExpiredData
        accessToken = Prefs.accessToken
        refreshToken = Prefs.refreshToken
        updateAuthRepository()
    }

    private fun saveToPrefs(authData: AuthData) {
        Prefs.uid = authData.uid
        Prefs.uidCkMd5 = authData.uidCkMd5
        Prefs.sid = authData.sid
        Prefs.sessData = authData.sessData
        Prefs.biliJct = authData.biliJct
        Prefs.isLogin = true
        Prefs.tokenExpiredData = Date(authData.tokenExpiredData)
        Prefs.accessToken = authData.accessToken
        Prefs.refreshToken = authData.refreshToken
    }

    private fun saveToPrefs() {
        Prefs.uid = uid
        Prefs.uidCkMd5 = uidCkMd5
        Prefs.sid = sid
        Prefs.sessData = sessData
        Prefs.biliJct = biliJct
        Prefs.isLogin = isLogin
        Prefs.tokenExpiredData = expiredDate
        Prefs.accessToken = accessToken
        Prefs.refreshToken = refreshToken
        updateAuthRepository()
    }

    suspend fun logout() = sessionMutex.withLock { logoutLocked() }

    private suspend fun logoutLocked() {
        val previousUid = uid
        clearAuth()
        db.userDao().findUserByUid(previousUid)?.let { db.userDao().delete(it) }
    }

    private fun resetUserInfo() {
        accountSession = infoCache.activate(if (isLogin) uid else 0)
        persistedInfo = null
        username = ""
        avatar = ""
    }

    private fun clearAuth() {
        logger.info { "Clear auth data in UserRepository" }
        uid = 0
        uidCkMd5 = ""
        sid = ""
        sessData = ""
        biliJct = ""
        isLogin = false
        expiredDate = Date(0)
        accessToken = ""
        refreshToken = ""
        resetUserInfo()
        saveToPrefs()
    }

    private fun updateAuthRepository() {
        authRepository.sessionData = sessData
        authRepository.biliJct = biliJct
        authRepository.accessToken = accessToken
        authRepository.mid = uid
        authRepository.buvid3 = Prefs.buvid3
    }

    private fun activateUser(authData: AuthData) {
        saveToPrefs(authData)
        reloadFromPrefs()
        resetUserInfo()
        BVApp.instance?.initRepository()
        BVApp.instance?.initProxy()
    }

    suspend fun setUser(user: UserDB) {
        sessionMutex.withLock { activateUser(AuthData.fromJson(user.auth)) }
        updateAvatar()
    }

    suspend fun addUser(authData: AuthData) {
        sessionMutex.withLock {
            val existing = db.userDao().findUserByUid(authData.uid)
            if (existing != null) {
                existing.auth = authData.toJson()
                db.userDao().update(existing)
            } else {
                db.userDao().insert(
                    UserDB(
                        uid = authData.uid,
                        username = "User ${authData.uid}",
                        avatar = "https://i0.hdslb.com/bfs/article/b6b843d84b84a3ba5526b09ebf538cd4b4c8c3f3.jpg",
                        auth = authData.toJson()
                    )
                )
            }
            activateUser(authData)
        }
        updateAvatar()
    }

    /** Shared by app startup, user page and avatar updates. No network request when logged out. */
    suspend fun refreshUserInfo(forceUpdate: Boolean = false): MyInfoData? {
        val (session, cookie) = sessionMutex.withLock {
            if (!isLogin || uid <= 0) return null
            accountSession to sessData
        }
        val data = try {
            infoCache.get(session, forceUpdate) {
                BiliHttpApi.getUserSelfInfo(sessData = cookie).getResponseData()
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            sessionMutex.withLock {
                // Includes same-uid re-login: identity, not just uid, guards invalidation.
                if (session !== accountSession) return null
                if (error is AuthFailureException && !BuildConfig.DEBUG) logoutLocked()
            }
            // Never log exception messages, URLs, cookies or auth data.
            logger.info { "Refresh user info failed (${error::class.simpleName})" }
            throw error
        } ?: return null

        return sessionMutex.withLock {
            if (session !== accountSession) return null
            username = data.name
            avatar = data.face
            if (persistedInfo !== data) {
                db.userDao().findUserByUid(session.uid)?.let { user ->
                    user.username = data.name
                    user.avatar = data.face
                    db.userDao().update(user)
                }
                persistedInfo = data
            }
            data
        }
    }

    suspend fun updateAvatar() {
        try {
            refreshUserInfo()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            logger.info { "Update user name and avatar failed" }
        }
    }

    suspend fun reloadAvatar() = sessionMutex.withLock {
        db.userDao().findUserByUid(uid)?.let {
            username = it.username
            avatar = it.avatar
        }
    }

    suspend fun findUserByUid(uid: Long): UserDB? = db.userDao().findUserByUid(uid)

    suspend fun updateUser(user: UserDB) {
        db.userDao().update(user)
    }
}

/** Identity distinguishes successive logins even when uid is unchanged. Contains no credentials. */
internal class AccountSession(val uid: Long)

/** In-memory, account-scoped single flight with expiration and failure backoff. */
internal class AccountInfoCache<T>(
    private val scope: CoroutineScope,
    private val uidOf: (T) -> Long,
    private val expiresAt: (T) -> Long,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxAgeMillis: Long = 15 * 60 * 1000L,
    private val retryMillis: Long = 60 * 1000L
) {
    private val lock = Any()
    private val mutableValues = MutableStateFlow<T?>(null)
    val values: StateFlow<T?> = mutableValues.asStateFlow()
    private var activeSession = AccountSession(0)
    private var inFlight: Deferred<Result<T?>>? = null
    private var validUntil = 0L
    private var retryAfter = 0L

    fun activate(uid: Long): AccountSession = synchronized(lock) {
        activeSession = AccountSession(uid)
        mutableValues.value = null
        validUntil = 0
        retryAfter = 0
        // Old requests may finish, but cannot publish or delay this account's request.
        inFlight = null
        activeSession
    }

    suspend fun get(session: AccountSession, force: Boolean = false, load: suspend () -> T): T? {
        val request = synchronized(lock) {
            if (session !== activeSession || session.uid <= 0) return null
            val now = clock()
            if (now < retryAfter || (!force && now < validUntil)) return mutableValues.value
            inFlight ?: scope.async(start = CoroutineStart.LAZY) {
                fetch(session, load)
            }.also { inFlight = it }
        }
        val result = request.await()
        return synchronized(lock) {
            if (session !== activeSession) null else result.getOrThrow()
        }
    }

    private suspend fun fetch(session: AccountSession, load: suspend () -> T): Result<T?> {
        return try {
            val data = load()
            check(uidOf(data) == session.uid) { "Account response does not match requested uid" }
            synchronized(lock) {
                if (session === activeSession) {
                    val now = clock()
                    val expiry = expiresAt(data)
                    validUntil = minOf(now + maxAgeMillis, expiry.takeIf { it > now } ?: Long.MAX_VALUE)
                    retryAfter = 0
                    mutableValues.value = data
                }
            }
            Result.success(data)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            synchronized(lock) {
                if (session === activeSession) retryAfter = clock() + retryMillis
            }
            Result.failure(error)
        } finally {
            synchronized(lock) {
                if (session === activeSession) inFlight = null
            }
        }
    }
}

internal fun isActiveMembership(type: Int, status: Int, dueDate: Long, now: Long): Boolean =
    type > 0 && status == 1 && dueDate > now
