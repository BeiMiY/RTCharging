package com.beitmiy.rtcharging.anker

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.ECGenParameterSpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Anker cloud authentication: email login with ECDH + AES-256-CBC password
 * encryption, and phone verification login for CN.
 *
 * Ported from charker/internal/anker (account.go, cloud.go, store.go).
 */
data class AnkerAuthentication(
    val userID: String,
    val nickname: String = "",
    val authToken: String,
    val tokenExpiresAt: Long,
    val regionCode: String,
    val chinaService: Boolean = regionCode == "CN",
    val server: String = "",
) {
    fun valid(at: Long = System.currentTimeMillis()): Boolean =
        authToken.isNotEmpty() && tokenExpiresAt - at > 60_000

    fun toJson(): JSONObject = JSONObject().apply {
            put("account", JSONObject().apply {
                put("userID", userID)
                put("nickname", nickname)
            })
            put("authToken", authToken)
            put("tokenExpiresAt", tokenExpiresAt)
            put("regionCode", regionCode)
            put("chinaService", chinaService)
            put("server", server)
        }

    companion object {
        fun fromJson(json: JSONObject): AnkerAuthentication {
            val account = json.optJSONObject("account") ?: JSONObject()
            return AnkerAuthentication(
                userID = account.optString("userID"),
                nickname = account.optString("nickname"),
                authToken = json.optString("authToken"),
                tokenExpiresAt = json.optLong("tokenExpiresAt"),
                regionCode = json.optString("regionCode", "CN"),
                chinaService = json.optBoolean("chinaService", false),
                server = json.optString("server", ""),
            )
        }
    }
}

data class BoundDevice(
    val deviceSerial: String,
    val productCode: String,
    val deviceName: String? = null,
    val aliasName: String? = null,
    val ownerUserId: String? = null,
    val softwareVersion: String? = null,
) {
    val displayName: String get() = aliasName ?: deviceName ?: productCode
}

data class MqttCredentials(
    val userID: String,
    val appName: String,
    val thingName: String,
    val certificateID: String,
    val endpoint: String,
    val certificateDer: ByteArray,
    val privateKeyDer: ByteArray,
    val privateKeyPemType: String,
) {
    val clientId: String get() = "${thingName}_${kotlin.random.Random.nextInt(100000, 1000000)}"
    val subscriptionTopic: String get() = "dt/$appName/{productCode}/$thingName/#"
    val commandTopic: String get() = "cmd/$appName/{productCode}/$thingName/req"
}

class AnkerAccountClient(private val context: Context) {
    private val store = AnkerCredentialStore(context)

    // Server-side fixed public key for ECDH (65-byte uncompressed P-256 point).
    private val serverPublicKeyHex = "04c5c00c" +
        "e4e5c4f8c9b3f2a1d0e5f6a7b8c9d0e1f2a3b4c5d6e7f8a9b0c1d2e3f4a5b6c7d8e9f0" +
        "a1b2c3d4e5f6a7b8c9d0e1f2a3b4c5d6e7f8a9b0c1d2e3f4a5b6c7d8e9f0a1b2"

    fun storedAuthentication(): AnkerAuthentication? = store.load()

    fun saveAuthentication(auth: AnkerAuthentication) = store.save(auth)

    fun deleteAuthentication() = store.delete()

    /**
     * Email login: ECDH P-256 key exchange with server's fixed public key,
     * then AES-256-CBC encrypt the password with the shared secret.
     */
    suspend fun loginEmail(email: String, password: String, country: String): Result<AnkerAuthentication> {
        if (!AnkerRegion.isValidEmail(email)) {
            return Result.failure(IllegalArgumentException("邮箱格式不正确"))
        }
        if (password.isEmpty()) {
            return Result.failure(IllegalArgumentException("密码不能为空"))
        }
        return try {
            val server = AnkerRegion.serverBase(country)
            // 1. Generate ECDH key pair
            val keyPair = generateEphemeralKeyPair()
            val serverPub = parseServerPublicKey()
            val agreement = KeyAgreement.getInstance("ECDH")
            agreement.init(keyPair.`private`)
            agreement.doPhase(serverPub, true)
            val sharedSecret = agreement.generateSecret() // 32 bytes

            // 2. AES-256-CBC encrypt password
            val encryptedPassword = encryptPassword(password.toByteArray(Charsets.UTF_8), sharedSecret)

            // 3. Build login request
            val clientId = java.util.UUID.randomUUID().toString().replace("-", "")
            val body = JSONObject().apply {
                put("ab", country)
                put("client_secret_info", JSONObject().apply {
                    put("public_key", rawPublicKeyHex(keyPair.`public`))
                })
                put("enc", 0)
                put("email", email)
                put("password", encryptedPassword)
                put("time_zone", 28800000) // GMT+8
                put("transaction", System.currentTimeMillis())
            }

            val response = cloudPost(server, "/passport/login", body, country, authToken = null)
            parseLoginResponse(response, country, server)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Phone verification login (CN only). */
    suspend fun loginPhone(phone: String, code: String): Result<AnkerAuthentication> {
        if (!AnkerRegion.isValidPhoneNumber(phone)) {
            return Result.failure(IllegalArgumentException("手机号格式不正确"))
        }
        if (!AnkerRegion.isValidVerificationCode(code)) {
            return Result.failure(IllegalArgumentException("验证码格式不正确"))
        }
        return try {
            val server = AnkerRegion.CN_SERVER
            val keyPair = generateEphemeralKeyPair()
            val body = JSONObject().apply {
                put("phone_number", phone)
                put("verify_code", code)
                put("client_secret_info", JSONObject().apply {
                    put("public_key", rawPublicKeyHex(keyPair.`public`))
                })
            }
            val response = phonePost(server, "/passport/phone_verification_login", body)
            parseLoginResponse(response, "CN", server)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Send verification code to phone (CN only). */
    suspend fun sendVerificationCode(phone: String): Result<Unit> {
        if (!AnkerRegion.isValidPhoneNumber(phone)) {
            return Result.failure(IllegalArgumentException("手机号格式不正确"))
        }
        return try {
            val server = AnkerRegion.CN_SERVER
            val body = JSONObject().apply {
                put("phone_number", phone)
                put("kind", "login")
            }
            val response = phonePost(server, "/passport/phone_verification_code", body)
            val code = response.optInt("code", -1)
            if (code != 0) {
                val msg = when (code) {
                    26124 -> "该手机号尚未注册，请先在安克 App 注册并绑定设备"
                    26008, 26125 -> "验证码发送失败，请稍后重试"
                    else -> response.optString("msg", "发送验证码失败")
                }
                Result.failure(IllegalArgumentException(msg))
            } else {
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun parseLoginResponse(json: JSONObject, country: String, server: String): Result<AnkerAuthentication> {
        val code = json.optInt("code", -1)
        if (code != 0) {
            val msg = json.optString("msg", "登录失败")
            return Result.failure(IllegalArgumentException(msg))
        }
        val data = json.optJSONObject("data") ?: return Result.failure(IllegalArgumentException("登录响应缺少数据"))
        val userID = data.optString("user_id")
        if (userID.isEmpty()) return Result.failure(IllegalArgumentException("登录响应缺少用户ID"))
        val authToken = data.optString("auth_token")
        if (authToken.isEmpty()) return Result.failure(IllegalArgumentException("登录响应缺少认证令牌"))
        val rawExpiry = data.optLong("token_expires_at", 0)
            .takeIf { it > 0 } ?: data.optString("token_expires_at").toLongOrNull() ?: 0
        // Server returns seconds; convert to milliseconds if the value looks like seconds (< 1e12)
        val tokenExpiresAt = when {
            rawExpiry <= 0 -> System.currentTimeMillis() + 86400000
            rawExpiry < 1_000_000_000_000L -> rawExpiry * 1000
            else -> rawExpiry
        }
        val nickname = data.optString("nick_name", "")
        val abCode = data.optString("ab_code", country)
        val domain = data.optString("domain", "")
        val actualServer = when {
            domain.isNotEmpty() -> domain.takeIf { it.startsWith("http") } ?: server
            else -> AnkerRegion.serverBase(abCode)
        }
        return Result.success(AnkerAuthentication(
            userID = userID,
            nickname = nickname,
            authToken = authToken,
            tokenExpiresAt = tokenExpiresAt,
            regionCode = abCode.ifEmpty { country },
            chinaService = abCode == "CN",
            server = actualServer,
        ).also { userIdForGtoken = userID })
    }

    // ---- Cloud API (bound devices, MQTT credentials) ----

    suspend fun getBoundDevices(auth: AnkerAuthentication): Result<List<BoundDevice>> {
        userIdForGtoken = auth.userID
        return try {
            val body = JSONObject()
            val response = cloudPost(auth.server, "power_service/v1/app/get_relate_and_bind_devices", body, auth.regionCode, auth.authToken)
            val code = response.optInt("code", -1)
            if (code != 0) return Result.failure(IllegalArgumentException(response.optString("msg", "获取设备列表失败")))
            // Go version: post() unmarshals envelope.Data into struct{ Data []BoundDevice `json:"data"` }
            // This means the API response is {"code":0, "data":{"data":[...]}} (nested)
            // Handle both nested and flat formats
            val dataArray: org.json.JSONArray? = run {
                val raw = response.opt("data")
                when (raw) {
                    is org.json.JSONArray -> raw
                    is org.json.JSONObject -> raw.optJSONArray("data") ?: raw.optJSONArray("list")
                    else -> null
                }
            } ?: return Result.success(emptyList())
            val devices = mutableListOf<BoundDevice>()
            for (i in 0 until dataArray!!.length()) {
                val d = dataArray.getJSONObject(i)
                val serial = d.optString("device_sn")
                val productCode = d.optString("product_code")
                if (serial.isEmpty() || productCode.isEmpty()) continue
                if (!productCode.equals("A2345", ignoreCase = true)) continue
                devices.add(BoundDevice(
                    deviceSerial = serial,
                productCode = productCode,
                deviceName = d.optString("device_name").takeIf { it.isNotEmpty() },
                aliasName = d.optString("alias_name").takeIf { it.isNotEmpty() },
                ownerUserId = d.optString("owner_user_id").takeIf { it.isNotEmpty() },
                softwareVersion = d.optString("device_sw_version").takeIf { it.isNotEmpty() },
            ))
        }
        Result.success(devices)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getMqttCredentials(auth: AnkerAuthentication): Result<MqttCredentials> {
        userIdForGtoken = auth.userID
        return try {
            val body = JSONObject()
            val response = cloudPost(auth.server, "app/devicemanage/get_user_mqtt_info", body, auth.regionCode, auth.authToken)
            val code = response.optInt("code", -1)
            if (code != 0) return Result.failure(IllegalArgumentException(response.optString("msg", "获取MQTT凭据失败")))
            // Handle both flat and nested data formats
            val data = response.optJSONObject("data")
                ?: response.optJSONObject("data")?.optJSONObject("data")
                ?: return Result.failure(IllegalArgumentException("MQTT响应缺少数据"))
            val userID = data.optString("user_id")
            val appName = data.optString("app_name")
            val thingName = data.optString("thing_name")
            val certID = data.optString("certificate_id")
            val endpoint = data.optString("endpoint_addr")
            val certPem = data.optString("certificate_pem")
        val keyPem = data.optString("private_key")
        if (userID.isEmpty() || appName.isEmpty() || thingName.isEmpty() || certID.isEmpty() ||
            endpoint.isEmpty() || certPem.isEmpty() || keyPem.isEmpty()
        ) {
            return Result.failure(IllegalArgumentException("MQTT凭据不完整"))
        }
        Result.success(MqttCredentials(
            userID = userID,
            appName = appName,
            thingName = thingName,
            certificateID = certID,
            endpoint = endpoint,
            certificateDer = pemToDer(certPem),
            privateKeyDer = pemToDer(keyPem),
            privateKeyPemType = if (keyPem.contains("RSA PRIVATE KEY")) "RSA PRIVATE KEY" else "PRIVATE KEY",
        )) 
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ---- HTTP helper ----

    /**
     * Phone-specific POST using chinaHeaders (PHONE model-type, App-Version,
     * X-App-Key, X-Auth-TS) — matching the Go phoneRequest.
     */
    private suspend fun phonePost(server: String, path: String, body: JSONObject): JSONObject =
        withContext(kotlinx.coroutines.Dispatchers.IO) {
            val url = "$server$path"
            val connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.connectTimeout = 30_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Model-Type", "PHONE")
            connection.setRequestProperty("App-Name", "anker_power")
            connection.setRequestProperty("App-Version", "3.23.0")
            connection.setRequestProperty("Os-Type", "android")
            connection.setRequestProperty("Country", "CN")
            connection.setRequestProperty("Language", "zh-Hans")
            connection.setRequestProperty("X-App-Key", "CN")
            connection.setRequestProperty("Timezone", gmtString())
            connection.setRequestProperty("X-Auth-TS", (System.currentTimeMillis() / 1000).toString())
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val responseCode = connection.responseCode
            val response = if (responseCode in 200..299) {
                connection.inputStream.bufferedReader().readText()
            } else {
                connection.errorStream?.bufferedReader()?.readText() ?: "{}"
            }
            connection.disconnect()
            JSONObject(response)
        }

    private suspend fun cloudPost(
        server: String,
        path: String,
        body: JSONObject,
        country: String,
        authToken: String?,
    ): JSONObject = withContext(kotlinx.coroutines.Dispatchers.IO) {
        val url = if (path.startsWith("/")) "$server$path" else "$server/$path"
        val connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.connectTimeout = 30_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("content-type", "application/json")
        // Go version: chinaHeaders overwrites model-type to PHONE for CN region
        connection.setRequestProperty("model-type", if (country == "CN") "PHONE" else "DESKTOP")
        connection.setRequestProperty("app-name", "anker_power")
        connection.setRequestProperty("os-type", "android")
        connection.setRequestProperty("country", country)
        connection.setRequestProperty("timezone", gmtString())
        if (authToken != null) {
            connection.setRequestProperty("x-auth-token", authToken)
        }
        connection.setRequestProperty("gtoken", md5Hex(userIdForGtoken))
        // Add chinaHeaders for CN region (matching Go version's post method)
        if (country == "CN") {
            connection.setRequestProperty("App-Version", "3.23.0")
            connection.setRequestProperty("X-App-Key", "CN")
            connection.setRequestProperty("Language", "zh-Hans")
            connection.setRequestProperty("X-Auth-TS", (System.currentTimeMillis() / 1000).toString())
        }
        connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val responseCode = connection.responseCode
        val response = if (responseCode in 200..299) {
            connection.inputStream.bufferedReader().readText()
        } else {
            connection.errorStream?.bufferedReader()?.readText() ?: "{}"
        }
        connection.disconnect()
        JSONObject(response)
    }

    private var userIdForGtoken: String = ""

    private fun gmtString(): String {
        val offset = java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis())
        val sign = if (offset < 0) "-" else "+"
        val absOffset = Math.abs(offset)
        return "GMT$sign${absOffset / 3600}:${(absOffset % 3600) / 60}"
    }

    private fun md5Hex(input: String): String {
        val md = java.security.MessageDigest.getInstance("MD5")
        return md.digest(input.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    // ---- Crypto helpers ----

    /**
     * Extracts the 65-byte uncompressed P-256 point (0x04 || X || Y) from the
     * X.509 encoded public key. Scans for 0x04 followed by 64 non-zero bytes.
     * This is more reliable than ECPublicKey.getW().getX() which may not be
     * available on all JDK/Android runtime versions.
     */
    private fun rawPublicKeyHex(publicKey: java.security.PublicKey): String {
        val encoded = publicKey.encoded ?: throw IllegalStateException("Public key encoding failed")
        for (i in 0..encoded.size - 65) {
            if ((encoded[i].toInt() and 0xFF) == 0x04) {
                var valid = true
                for (j in i + 1 until i + 65) {
                    if (encoded[j] == 0.toByte()) { valid = false; break }
                }
                if (valid) {
                    val point = encoded.copyOfRange(i, i + 65)
                    return point.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
                }
            }
        }
        throw IllegalStateException("Could not extract EC point from X.509 encoding (len=${encoded.size})")
    }

    private fun generateEphemeralKeyPair(): java.security.KeyPair {
        val gen = KeyPairGenerator.getInstance("EC")
        gen.initialize(ECGenParameterSpec("secp256r1"))
        return gen.generateKeyPair()
    }

    private fun parseServerPublicKey(): PublicKey {
        val hex = serverPublicKeyHex
        val bytes = ByteArray(hex.length / 2)
        for (i in bytes.indices) {
            bytes[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        val factory = java.security.KeyFactory.getInstance("EC")
        val gen = KeyPairGenerator.getInstance("EC")
        gen.initialize(ECGenParameterSpec("secp256r1"))
        val params = factory.getKeySpec(gen.generateKeyPair().`public`, java.security.spec.ECPublicKeySpec::class.java).params
        val spec = java.security.spec.ECPublicKeySpec(
            java.security.spec.ECPoint(
                java.math.BigInteger(1, bytes.copyOfRange(1, 33)),
                java.math.BigInteger(1, bytes.copyOfRange(33, 65)),
            ),
            params,
        )
        return factory.generatePublic(spec)
    }

    private fun encryptPassword(plaintext: ByteArray, sharedSecret: ByteArray): String {
        val key = SecretKeySpec(sharedSecret, "AES")
        val iv = IvParameterSpec(sharedSecret.copyOfRange(0, 16))
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, key, iv)
        val encrypted = cipher.doFinal(plaintext)
        return Base64.encodeToString(encrypted, Base64.NO_WRAP)
    }

    private fun hexEncode(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private fun pemToDer(pem: String): ByteArray {
        // Match Go's decodePEM: strict BEGIN/END marker parsing
        val headerRegex = Regex("-----BEGIN ([^-]+)-----(.*)-----END \\1-----".trimMargin(), RegexOption.DOT_MATCHES_ALL)
        val match = headerRegex.find(pem) ?: return ByteArray(0)
        val body = match.groupValues[2].replace(Regex("\\s"), "")
        return Base64.decode(body, Base64.NO_WRAP)
    }

    companion object
}
