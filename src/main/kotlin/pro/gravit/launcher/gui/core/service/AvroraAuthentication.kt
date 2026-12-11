package pro.gravit.launcher.gui.core.service

import com.google.gson.JsonObject
import java.util.concurrent.CompletableFuture

class AvroraAuthentication(origin: String) {
    companion object {
        @JvmStatic
        fun configuredOrigin(): String? =
            System.getenv("AVRORA_LAUNCHER_AUTH_URL")?.takeIf(String::isNotBlank)
    }

    private val api = AvroraJsonClient(origin)

    class Tokens(val accessToken: String, val refreshToken: String)

    fun register(username: String, email: String, password: String): CompletableFuture<Unit> =
        api.postNoContent("/api/v1/auth/register", mapOf("username" to username, "email" to email, "password" to password))

    fun resendVerification(email: String): CompletableFuture<Unit> =
        api.postNoContent("/api/v1/auth/email/resend", mapOf("email" to email))

    fun verifyEmail(token: String): CompletableFuture<Unit> =
        api.postNoContent("/api/v1/auth/email/verify", mapOf("token" to token))

    fun login(username: String, password: String): CompletableFuture<Tokens> =
        api.post("/api/v1/auth/login", mapOf("username" to username, "password" to password), 200)
            .thenApply(::tokens)

    fun logout(accessToken: String): CompletableFuture<Unit> =
        api.postNoContent("/api/v1/auth/logout", emptyMap<String, String>(), accessToken)

    fun revoke(refreshToken: String): CompletableFuture<Unit> =
        api.postNoContent("/api/v1/auth/revoke", mapOf("refreshToken" to refreshToken))

    fun refresh(refreshToken: String): CompletableFuture<Tokens> =
        api.post("/api/v1/auth/refresh", mapOf("refreshToken" to refreshToken), 200)
            .thenApply(::tokens)

    private fun tokens(response: JsonObject): Tokens {
        check(response.getAsJsonPrimitive("tokenType")?.asString == "Bearer") { "Unsupported Avrora token type" }
        val access = response.getAsJsonPrimitive("accessToken")
        val refresh = response.getAsJsonPrimitive("refreshToken")
        check(access?.isString == true && refresh?.isString == true &&
            access.asString.isNotBlank() && refresh.asString.isNotBlank()) { "Invalid Avrora session response" }
        return Tokens(access.asString, refresh.asString)
    }
}
