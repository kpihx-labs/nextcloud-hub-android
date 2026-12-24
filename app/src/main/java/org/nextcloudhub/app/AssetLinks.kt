package org.nextcloudhub.app

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class AssetLinkStatement(
    val relation: List<String> = emptyList(),
    val target: AssetLinkTarget
)

@Serializable
data class AssetLinkTarget(
    val namespace: String,
    val package_name: String? = null,
    val sha256_cert_fingerprints: List<String> = emptyList()
)

sealed interface AssetLinksOutcome {
    data class Verified(val fingerprint: String) : AssetLinksOutcome
    data class Mismatch(val reason: String) : AssetLinksOutcome
    data class Error(val detail: String) : AssetLinksOutcome
}

/** Typed parsing, generation and verification of Digital Asset Links statements. */
object AssetLinks {
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    fun buildSnippet(packageName: String, sha256Fingerprint: String): String {
        val statement = AssetLinkStatement(
            relation = listOf(UrlRules.RELATION_HANDLE_ALL_URLS),
            target = AssetLinkTarget(
                namespace = "android_app",
                package_name = packageName,
                sha256_cert_fingerprints = listOf(sha256Fingerprint)
            )
        )
        return json.encodeToString(listOf(statement))
    }

    fun parse(body: String): List<AssetLinkStatement> =
        json.decodeFromString(body)

    fun verify(
        body: String,
        packageName: String,
        sha256Fingerprint: String
    ): AssetLinksOutcome = runCatching {
        val statements = parse(body)
        val packageStatements = statements.filter {
            it.target.namespace == "android_app" &&
                it.target.package_name == packageName &&
                it.relation.contains(UrlRules.RELATION_HANDLE_ALL_URLS)
        }
        if (packageStatements.isEmpty()) {
            AssetLinksOutcome.Mismatch("no_statement")
        } else if (packageStatements.any { statement ->
            statement.target.sha256_cert_fingerprints.any {
                it.equals(sha256Fingerprint, ignoreCase = true)
            }
        }) {
            AssetLinksOutcome.Verified(sha256Fingerprint)
        } else {
            AssetLinksOutcome.Mismatch("fingerprint_mismatch")
        }
    }.getOrElse { AssetLinksOutcome.Error(it.message ?: "parse_error") }
}
