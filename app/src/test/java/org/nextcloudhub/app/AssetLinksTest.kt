package org.nextcloudhub.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AssetLinksTest {
    private val packageName = "org.nextcloudhub.app"
    private val fingerprint = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:" +
        "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"

    @Test
    fun buildsValidAssetLinksSnippet() {
        val snippet = AssetLinks.buildSnippet(packageName, fingerprint)
        val statements = AssetLinks.parse(snippet)
        assertEquals(1, statements.size)
        assertEquals(listOf(UrlRules.RELATION_HANDLE_ALL_URLS), statements[0].relation)
        assertEquals("android_app", statements[0].target.namespace)
        assertEquals(packageName, statements[0].target.package_name)
        assertEquals(listOf(fingerprint), statements[0].target.sha256_cert_fingerprints)
        assertTrue(snippet.contains("org.nextcloudhub.app"))
    }

    @Test
    fun verifiesMatchingFingerprintCaseInsensitively() {
        val snippet = AssetLinks.buildSnippet(packageName, fingerprint)
        val result = AssetLinks.verify(snippet, packageName, fingerprint.lowercase())
        assertTrue(result is AssetLinksOutcome.Verified)
    }

    @Test
    fun detectsFingerprintAndPackageMismatch() {
        val snippet = AssetLinks.buildSnippet(packageName, fingerprint)
        val otherFingerprint = fingerprint.replaceFirst("AA", "01")
        val fpResult = AssetLinks.verify(snippet, packageName, otherFingerprint)
        assertEquals(AssetLinksOutcome.Mismatch("fingerprint_mismatch"), fpResult)

        val packageResult = AssetLinks.verify(snippet, "org.example.other", fingerprint)
        assertEquals(AssetLinksOutcome.Mismatch("no_statement"), packageResult)
    }

    @Test
    fun requiresHandleAllUrlsRelation() {
        val body = """[{"relation":["delegate_permission/common.get_login_creds"],
            "target":{"namespace":"android_app","package_name":"$packageName",
            "sha256_cert_fingerprints":["$fingerprint"]}}]"""
        assertEquals(
            AssetLinksOutcome.Mismatch("no_statement"),
            AssetLinks.verify(body, packageName, fingerprint)
        )
    }

    @Test
    fun toleratesUnknownFieldsAndMultipleStatements() {
        val body = """[{"relation":["delegate_permission/common.query_file"],
            "target":{"namespace":"web","site":"https://cloud.example.com"}},
            {"relation":["delegate_permission/common.handle_all_urls"],
            "target":{"namespace":"android_app","package_name":"$packageName",
            "sha256_cert_fingerprints":["00:11","$fingerprint"],"extra":"ignored"}}]"""
        assertTrue(AssetLinks.verify(body, packageName, fingerprint) is AssetLinksOutcome.Verified)
    }

    @Test
    fun reportsInvalidJsonAsError() {
        assertTrue(AssetLinks.verify("not json", packageName, fingerprint) is AssetLinksOutcome.Error)
    }
}
