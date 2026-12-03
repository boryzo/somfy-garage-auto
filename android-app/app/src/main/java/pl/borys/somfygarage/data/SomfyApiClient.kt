package pl.borys.somfygarage.data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class SomfyDevice(
    val label: String,
    val deviceUrl: String,
    val uiClass: String,
    val commands: List<String>,
)

class SomfyApiException(message: String) : Exception(message)

class SomfyApiClient(
    private val sessionStore: SessionStore,
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val tokenMutex = Mutex()

    fun currentSession(): SomfySession? = sessionStore.load()

    fun logout() {
        sessionStore.clearSession()
    }

    suspend fun login(email: String, password: String): List<SomfyDevice> = tokenMutex.withLock {
        val ssoAccessToken = fetchSomfySsoToken(email.trim(), password)
        val ginaiteToken = exchangeForGinaiteToken(ssoAccessToken)
        val site = discoverPrimarySite(ginaiteToken.accessToken)

        val initialSession = SomfySession(
            refreshToken = ginaiteToken.refreshToken,
            siteOid = site.siteOid,
            region = site.region,
            endpoint = site.endpoint,
            gatewayId = site.gatewayId,
        )
        sessionStore.save(initialSession)

        val scopedSession = refreshSiteTokenLocked(initialSession)
        val devices = fetchDevicesWithToken(scopedSession.endpoint, scopedSession.accessToken!!)

        val preferred = pickPreferredGarageDevice(devices)
        if (preferred != null) {
            sessionStore.updateDevice(preferred.deviceUrl, preferred.label)
        }
        devices
    }

    suspend fun refreshDevices(): List<SomfyDevice> {
        val session = ensureValidAccessToken(forceRefresh = false)
        return try {
            fetchDevicesWithToken(session.endpoint, session.accessToken!!)
        } catch (e: UnauthorizedException) {
            val refreshed = ensureValidAccessToken(forceRefresh = true)
            fetchDevicesWithToken(refreshed.endpoint, refreshed.accessToken!!)
        }
    }

    suspend fun sendCommand(commandName: String): String {
        val session = ensureValidAccessToken(forceRefresh = false)
        val deviceUrl = session.deviceUrl
            ?: throw SomfyApiException("Nie wybrano urządzenia bramy.")

        return try {
            executeCommandWithToken(session.endpoint, session.accessToken!!, deviceUrl, commandName)
        } catch (e: UnauthorizedException) {
            val refreshed = ensureValidAccessToken(forceRefresh = true)
            executeCommandWithToken(refreshed.endpoint, refreshed.accessToken!!, deviceUrl, commandName)
        }
    }

    private suspend fun ensureValidAccessToken(forceRefresh: Boolean): SomfySession =
        tokenMutex.withLock {
            val session = sessionStore.load()
                ?: throw SomfyApiException("Brak sesji. Zaloguj się w aplikacji na telefonie.")

            val now = System.currentTimeMillis()
            val hasValidToken = !forceRefresh &&
                !session.accessToken.isNullOrBlank() &&
                now < (session.accessTokenExpiresAtMs - TOKEN_EXPIRY_BUFFER_MS)

            if (hasValidToken) {
                return@withLock session
            }
            refreshSiteTokenLocked(session)
        }

    private fun fetchSomfySsoToken(email: String, password: String): String {
        val body = FormBody.Builder()
            .add("grant_type", "password")
            .add("client_id", SOMFY_CLIENT_ID)
            .add("client_secret", SOMFY_CLIENT_SECRET)
            .add("username", email)
            .add("password", password)
            .build()

        val request = Request.Builder()
            .url("$SOMFY_API/oauth/oauth/v2/token/jwt")
            .post(body)
            .build()

        http.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            val json = runCatching { JSONObject(raw) }.getOrNull()
            if (json?.optString("message") == "error.invalid.grant") {
                throw SomfyApiException("Błędny email lub hasło Somfy.")
            }
            if (!response.isSuccessful) {
                throw SomfyApiException("Błąd logowania Somfy (${response.code}).")
            }
            val token = json?.optString("access_token").orEmpty()
            if (token.isBlank()) {
                throw SomfyApiException("Somfy nie zwróciło tokenu dostępu.")
            }
            return token
        }
    }

    private data class TokenPair(
        val accessToken: String,
        val refreshToken: String,
        val expiresInSec: Long,
    )

    private fun exchangeForGinaiteToken(ssoAccessToken: String): TokenPair {
        val body = FormBody.Builder()
            .add("grant_type", SOMFY_TOKEN_EXCHANGE_GRANT)
            .add("client_id", SOMFY_CLIENT_ID)
            .add("subject_token", ssoAccessToken)
            .add("subject_issuer", SOMFY_SUBJECT_ISSUER)
            .add("subject_token_type", SOMFY_SUBJECT_TOKEN_TYPE)
            .build()

        val request = Request.Builder()
            .url(SOMFY_GINAITE_TOKEN_URL)
            .post(body)
            .build()

        http.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw SomfyApiException("Błąd wymiany tokenu (${response.code}).")
            }
            val json = JSONObject(raw)
            val accessToken = json.optString("access_token")
            val refreshToken = json.optString("refresh_token")
            val expiresIn = json.optLong("expires_in", 300L)
            if (accessToken.isBlank() || refreshToken.isBlank()) {
                throw SomfyApiException("Niekompletny token z serwera Somfy.")
            }
            return TokenPair(accessToken, refreshToken, expiresIn)
        }
    }

    private data class SiteSelection(
        val siteOid: String,
        val region: String,
        val endpoint: String,
        val gatewayId: String?,
    )

    private fun discoverPrimarySite(accountAccessToken: String): SiteSelection {
        val request = Request.Builder()
            .url("$SOMFY_BOB_SITE_API/sites?withGateways=true&limit=20&offset=0")
            .header("Authorization", "Bearer $accountAccessToken")
            .header("X-Api-Key", SOMFY_BOB_API_KEY)
            .get()
            .build()

        http.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw SomfyApiException("Nie udało się pobrać listy bramek (${response.code}).")
            }
            val json = JSONObject(raw)
            val results = json.optJSONArray("results") ?: JSONArray()
            for (i in 0 until results.length()) {
                val site = results.getJSONObject(i)
                val siteOid = site.optString("siteOID")
                val country = site.optString("country").uppercase()
                val subSites = site.optJSONArray("subSites") ?: continue
                for (j in 0 until subSites.length()) {
                    val sub = subSites.getJSONObject(j)
                    val gateways = sub.optJSONArray("gateways") ?: continue
                    if (gateways.length() > 0) {
                        val gwId = gateways.getJSONObject(0).optString("gatewayId").ifBlank { null }
                        val region = regionForCountry(country)
                        val endpoint = REGION_ENDPOINTS[region] ?: REGION_ENDPOINTS.getValue("EMEA")
                        return SiteSelection(
                            siteOid = siteOid,
                            region = region,
                            endpoint = endpoint,
                            gatewayId = gwId,
                        )
                    }
                }
            }
            throw SomfyApiException("Nie znaleziono żadnej bramki na koncie Somfy.")
        }
    }

    private fun refreshSiteTokenLocked(session: SomfySession): SomfySession {
        val body = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("client_id", SOMFY_CLIENT_ID)
            .add("refresh_token", session.refreshToken)
            .build()

        val request = Request.Builder()
            .url("$SOMFY_GINAITE_TOKEN_URL?siteOID=${session.siteOid}")
            .post(body)
            .build()

        http.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val err = runCatching { JSONObject(raw).optString("error") }.getOrNull()
                if (err == "invalid_grant") {
                    throw SomfyApiException("Sesja wygasła. Zaloguj się ponownie w aplikacji.")
                }
                throw SomfyApiException("Błąd odświeżania tokenu (${response.code}).")
            }
            val json = JSONObject(raw)
            val accessToken = json.optString("access_token")
            val rotatedRefresh = json.optString("refresh_token").ifBlank { session.refreshToken }
            val expiresIn = json.optLong("expires_in", 300L)
            if (accessToken.isBlank()) {
                throw SomfyApiException("Serwer nie zwrócił access_token.")
            }

            val updated = session.copy(
                refreshToken = rotatedRefresh,
                accessToken = accessToken,
                accessTokenExpiresAtMs = System.currentTimeMillis() + (expiresIn * 1000L),
            )
            sessionStore.save(updated)
            return updated
        }
    }

    private fun fetchDevicesWithToken(endpoint: String, accessToken: String): List<SomfyDevice> {
        val request = Request.Builder()
            .url("${endpoint}setup/devices")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        http.newCall(request).execute().use { response ->
            if (response.code == 401) throw UnauthorizedException()
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw SomfyApiException("Błąd pobierania urządzeń (${response.code}).")
            }
            val array = JSONArray(raw)
            val devices = mutableListOf<SomfyDevice>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val def = obj.optJSONObject("definition") ?: continue
                val cmdArray = def.optJSONArray("commands") ?: JSONArray()
                val cmds = mutableListOf<String>()
                for (c in 0 until cmdArray.length()) {
                    val cmdName = cmdArray.getJSONObject(c).optString("commandName")
                    if (cmdName.isNotBlank()) cmds += cmdName
                }
                if (cmds.isEmpty()) continue
                devices += SomfyDevice(
                    label = obj.optString("label", "Urządzenie"),
                    deviceUrl = obj.optString("deviceURL"),
                    uiClass = obj.optString("uiClass", def.optString("uiClass", "Unknown")),
                    commands = cmds,
                )
            }
            return devices
        }
    }

    private fun executeCommandWithToken(
        endpoint: String,
        accessToken: String,
        deviceUrl: String,
        commandName: String,
    ): String {
        val payload = JSONObject().apply {
            put("label", "SomfyGarageAuto")
            put(
                "actions",
                JSONArray().put(
                    JSONObject().apply {
                        put("deviceURL", deviceUrl)
                        put("commands", JSONArray().put(JSONObject().put("name", commandName)))
                    }
                ),
            )
        }

        val request = Request.Builder()
            .url("${endpoint}exec/apply")
            .header("Authorization", "Bearer $accessToken")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        http.newCall(request).execute().use { response ->
            if (response.code == 401) throw UnauthorizedException()
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val msg = runCatching { JSONObject(raw).optString("error") }.getOrNull()
                throw SomfyApiException(
                    "Błąd komendy $commandName (${response.code})${if (!msg.isNullOrBlank()) ": $msg" else ""}"
                )
            }
            return runCatching { JSONObject(raw).optString("execId") }.getOrDefault("")
        }
    }

    private fun pickPreferredGarageDevice(devices: List<SomfyDevice>): SomfyDevice? {
        return devices.firstOrNull {
            it.uiClass.equals("GarageDoor", ignoreCase = true) ||
                it.uiClass.equals("Gate", ignoreCase = true)
        } ?: devices.firstOrNull {
            it.commands.contains("open") && it.commands.contains("close")
        } ?: devices.firstOrNull()
    }

    private fun regionForCountry(country: String): String {
        return when (country) {
            "CA", "US", "MX" -> "SNABA"
            "AU", "HK", "IN", "ID", "JP", "MY", "NZ", "PH", "SG", "TW", "TH", "VN", "KR", "CN" -> "APAC"
            else -> "EMEA"
        }
    }

    private class UnauthorizedException : IOException()

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        const val TOKEN_EXPIRY_BUFFER_MS = 30_000L

        const val SOMFY_API = "https://accounts.somfy.com"
        const val SOMFY_CLIENT_ID =
            "0d8e920c-1478-11e7-a377-02dd59bd3041_1ewvaqmclfogo4kcsoo0c8k4kso884owg08sg8c40sk4go4ksg"
        const val SOMFY_CLIENT_SECRET =
            "12k73w1n540g8o4cokg0cw84cog840k84cwggscwg884004kgk"

        const val SOMFY_GINAITE_TOKEN_URL =
            "https://ginaite-prod.ovkube.net/realms/somfy-tahoma/protocol/openid-connect/token"
        const val SOMFY_SUBJECT_ISSUER = "somfy-customer"
        const val SOMFY_TOKEN_EXCHANGE_GRANT =
            "urn:ietf:params:oauth:grant-type:token-exchange"
        const val SOMFY_SUBJECT_TOKEN_TYPE =
            "urn:ietf:params:oauth:token-type:access_token"

        const val SOMFY_BOB_SITE_API =
            "https://backoffice-service.ovkube.net/site-api/public/v1"
        const val SOMFY_BOB_API_KEY = "184638B3FBE874ACD24C14FBD657B"

        val REGION_ENDPOINTS = mapOf(
            "EMEA" to "https://ha101-1.overkiz.com/enduser-mobile-web/enduserAPI/",
            "APAC" to "https://ha201-1.overkiz.com/enduser-mobile-web/enduserAPI/",
            "SNABA" to "https://ha401-1.overkiz.com/enduser-mobile-web/enduserAPI/",
        )
    }
}
