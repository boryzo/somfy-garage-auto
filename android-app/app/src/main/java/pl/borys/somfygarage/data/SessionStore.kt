package pl.borys.somfygarage.data

import android.content.Context

data class SomfySession(
    val refreshToken: String,
    val siteOid: String,
    val region: String,
    val endpoint: String,
    val gatewayId: String?,
    val accessToken: String? = null,
    val accessTokenExpiresAtMs: Long = 0L,
    val deviceUrl: String? = null,
    val deviceLabel: String? = null,
)

class SessionStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    @Synchronized
    fun load(): SomfySession? {
        val refreshToken = prefs.getString(KEY_REFRESH_TOKEN, null) ?: return null
        val siteOid = prefs.getString(KEY_SITE_OID, null) ?: return null
        val region = prefs.getString(KEY_REGION, null) ?: return null
        val endpoint = prefs.getString(KEY_ENDPOINT, null) ?: return null
        return SomfySession(
            refreshToken = refreshToken,
            siteOid = siteOid,
            region = region,
            endpoint = endpoint,
            gatewayId = prefs.getString(KEY_GATEWAY_ID, null),
            accessToken = prefs.getString(KEY_ACCESS_TOKEN, null),
            accessTokenExpiresAtMs = prefs.getLong(KEY_ACCESS_EXPIRES_AT, 0L),
            deviceUrl = prefs.getString(KEY_DEVICE_URL, null),
            deviceLabel = prefs.getString(KEY_DEVICE_LABEL, null),
        )
    }

    @Synchronized
    fun save(session: SomfySession) {
        prefs.edit()
            .putString(KEY_REFRESH_TOKEN, session.refreshToken)
            .putString(KEY_SITE_OID, session.siteOid)
            .putString(KEY_REGION, session.region)
            .putString(KEY_ENDPOINT, session.endpoint)
            .putString(KEY_GATEWAY_ID, session.gatewayId)
            .putString(KEY_ACCESS_TOKEN, session.accessToken)
            .putLong(KEY_ACCESS_EXPIRES_AT, session.accessTokenExpiresAtMs)
            .putString(KEY_DEVICE_URL, session.deviceUrl)
            .putString(KEY_DEVICE_LABEL, session.deviceLabel)
            .apply()
    }

    @Synchronized
    fun updateDevice(deviceUrl: String, deviceLabel: String) {
        prefs.edit()
            .putString(KEY_DEVICE_URL, deviceUrl)
            .putString(KEY_DEVICE_LABEL, deviceLabel)
            .apply()
    }

    @Synchronized
    fun isRetryOpenAfterDelay(): Boolean {
        if (prefs.contains(KEY_RETRY_OPEN_DELAY)) {
            return prefs.getBoolean(KEY_RETRY_OPEN_DELAY, false)
        }
        return prefs.getBoolean(KEY_LEGACY_RETRY_OPEN_4S, false)
    }

    @Synchronized
    fun setRetryOpenAfterDelay(enabled: Boolean) {
        prefs.edit()
            .putBoolean(KEY_RETRY_OPEN_DELAY, enabled)
            .remove(KEY_LEGACY_RETRY_OPEN_4S)
            .apply()
    }

    @Synchronized
    fun getRetryDelaySeconds(): Int {
        return prefs.getInt(KEY_RETRY_DELAY_SECONDS, DEFAULT_RETRY_DELAY_SECONDS)
            .coerceIn(MIN_RETRY_DELAY_SECONDS, MAX_RETRY_DELAY_SECONDS)
    }

    @Synchronized
    fun setRetryDelaySeconds(seconds: Int) {
        prefs.edit()
            .putInt(
                KEY_RETRY_DELAY_SECONDS,
                seconds.coerceIn(MIN_RETRY_DELAY_SECONDS, MAX_RETRY_DELAY_SECONDS),
            )
            .apply()
    }

    @Synchronized
    fun clearSession() {
        val retryEnabled = isRetryOpenAfterDelay()
        val retryDelaySec = getRetryDelaySeconds()
        prefs.edit()
            .clear()
            .putBoolean(KEY_RETRY_OPEN_DELAY, retryEnabled)
            .putInt(KEY_RETRY_DELAY_SECONDS, retryDelaySec)
            .apply()
    }

    companion object {
        const val MIN_RETRY_DELAY_SECONDS = 1
        const val MAX_RETRY_DELAY_SECONDS = 60
        const val DEFAULT_RETRY_DELAY_SECONDS = 8

        private const val PREFS_NAME = "somfy_garage_session"
        private const val KEY_REFRESH_TOKEN = "refresh_token"
        private const val KEY_SITE_OID = "site_oid"
        private const val KEY_REGION = "region"
        private const val KEY_ENDPOINT = "endpoint"
        private const val KEY_GATEWAY_ID = "gateway_id"
        private const val KEY_ACCESS_TOKEN = "access_token"
        private const val KEY_ACCESS_EXPIRES_AT = "access_expires_at"
        private const val KEY_DEVICE_URL = "device_url"
        private const val KEY_DEVICE_LABEL = "device_label"
        private const val KEY_RETRY_OPEN_DELAY = "retry_open_delay"
        private const val KEY_LEGACY_RETRY_OPEN_4S = "retry_open_4s"
        private const val KEY_RETRY_DELAY_SECONDS = "retry_delay_seconds"
    }
}
