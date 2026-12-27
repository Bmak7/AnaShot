package app.anashot

import app.anashot.api.MatchProvider
import java.security.MessageDigest

fun ByteArray.sha256(): String =
    MessageDigest.getInstance("SHA-256").digest(this).joinToString("") { "%02x".format(it) }

data class Entry(
    val id: String,
    val name: String,
    val version: Int,
    val api: Int,
    val minSdk: Int,
    val className: String,
    val url: String,
    val digest: String,
    val revoked: Boolean,
    val jvmUrl: String? = null,
    val jvmDigest: String? = null
)

data class Installed(val entry: Entry, val provider: MatchProvider)
