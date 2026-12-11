package io.nekohasekai.sfa.bg

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RootDiagnosticsTest {
    @Test
    fun categorizesRoutingFailureWithoutEchoingPrivateContent() {
        val report = RootDiagnostics.classify("iptables failed: Permission denied errno=13 https://private.example/token password=secret")
        assertTrue(report.contains("iptables"))
        assertTrue(report.contains("permission_denied"))
        assertTrue(report.contains("errno=13"))
        assertFalse(report.contains("private.example"))
        assertFalse(report.contains("secret"))
    }

    @Test
    fun doesNotEchoUnknownCoreLog() {
        assertTrue(RootDiagnostics.classify("connected to confidential.example with private token").isEmpty())
    }

    @Test
    fun detectsOwnedResourceAndStartupStage() {
        val report = RootDiagnostics.classify("owned resource cleanup incomplete; core start failed: stage=spawn setupErrno=2")
        assertTrue(report.contains("owned_resource_reconcile"))
        assertTrue(report.contains("cleanup_incomplete"))
        assertTrue(report.contains("stage=spawn"))
        assertTrue(report.contains("setuperrno=2"))
    }
}
