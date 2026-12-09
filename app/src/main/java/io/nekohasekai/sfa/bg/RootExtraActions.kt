// Based on AsteriskBOX service.d and AsteriskEnhance installer contracts.
// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

import android.content.Context
import com.topjohnwu.superuser.Shell
import io.nekohasekai.sfa.database.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal object RootExtraActions {
    private const val BOOT = "/data/adb/service.d/singbox_yj_start.sh"
    private const val MARKER = "# Managed by SingBox_YJ"
    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun execute(command: String): List<String> {
        val result = Shell.cmd(command).exec()
        check(result.isSuccess) { (result.err + result.out).joinToString("\n").takeLast(2000).ifBlank { "Root command failed" } }
        return result.out
    }

    suspend fun setBoot(context: Context, enabled: Boolean) = withContext(Dispatchers.IO) {
        check(android.os.Process.myUid() / 100000 == 0) { "Root boot currently supports Android owner user only" }
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val guard = "if [ -L $BOOT ]; then exit 1; fi; if [ -e $BOOT ]; then grep -Fxq " + quote(MARKER) + " $BOOT || exit 1; fi"
        if (enabled) {
            val component = context.packageName + "/io.nekohasekai.sfa.bg.RootDaemonService"
            val script = """
                #!/system/bin/sh
                $MARKER
                # Wait for credential-encrypted app data. Never change sys.boot_completed.
                (
                  n=0
                  while [ "${'$'}(getprop sys.boot_completed)" != 1 ] || ! am get-started-user-state 0 2>/dev/null | grep -q RUNNING_UNLOCKED; do
                    n=${'$'}((n+1))
                    [ "${'$'}n" -lt 300 ] || exit 0
                    sleep 2
                  done
                  am start-foreground-service --user 0 -n ${quote(component)} --ez syj_boot true >/dev/null 2>&1
                ) &
            """.trimIndent() + "\n"
            execute("set -eu; mkdir -p /data/adb/service.d; $guard; umask 077; " +
                "tmp=\$(mktemp /data/adb/service.d/.syj-XXXXXX); trap 'rm -f \"\$tmp\"' EXIT; " +
                "printf '%s' " + quote(script) + " > \"\$tmp\"; chmod 700 \"\$tmp\"; mv -f \"\$tmp\" $BOOT")
        } else {
            execute("set -eu; $guard; rm -f $BOOT")
        }
        Settings.rootBootEnabled = enabled
        Settings.dataStore.flush()
    }

    suspend fun inspectEnhancement(context: Context): String = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val daemon = File(context.applicationInfo.nativeLibraryDir, "libasteriskd.so")
        val output = execute("/system/bin/toybox timeout -s TERM -k 2 5 " + quote(daemon.absolutePath) + " enhancement-info").joinToString("\n")
        if (output == "AE_UNAVAILABLE") return@withContext "AsteriskEnhance unavailable (install / reboot required)"
        check(output.startsWith("AE_INFO 1\n") && output.length <= 512) { "Unexpected DNS module response" }
        output
    }

    suspend fun installEnhancement(context: Context) = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val archive = File.createTempFile("asterisk-enhance-", ".zip", context.cacheDir)
        try {
            context.assets.open("enhance/asterisk-enhance.zip").use { input ->
                archive.outputStream().use { input.copyTo(it) }
            }
            val manager = execute("if [ -x /data/adb/apd ]; then echo apatch; " +
                "elif [ -x /data/adb/ksud ]; then echo ksu; elif command -v magisk >/dev/null 2>&1 && magisk -V >/dev/null 2>&1; then echo magisk; else echo unsupported; fi").joinToString("").trim()
            val cli = when (manager) {
                "apatch" -> "/data/adb/apd module install"
                "ksu" -> "/data/adb/ksud module install"
                "magisk" -> "magisk --install-module"
                else -> error("Unsupported root manager")
            }
            // The installer itself checks Zygisk Next and ABI. Never install
            // Zygisk Next, enable another module or reboot automatically.
            execute("set -e; [ -d /data/adb/modules/zygisksu ]; /system/bin/toybox timeout -s TERM -k 5 120 $cli " + quote(archive.absolutePath))
        } finally {
            archive.delete()
        }
    }
}
}(getprop sys.boot_completed)" != 1 ] || ! am get-started-user-state 0 2>/dev/null | grep -q RUNNING_UNLOCKED; do
                    n=\$((n+1))
                    [ "\$n" -lt 300 ] || exit 0
                    sleep 2
                  done
                  am start-foreground-service --user 0 -n ${quote(component)} --ez syj_boot true >/dev/null 2>&1
                ) &
            """.trimIndent() + "\n"
            execute("set -eu; mkdir -p /data/adb/service.d; $guard; umask 077; " +
                "tmp=\$(mktemp /data/adb/service.d/.syj-XXXXXX); trap 'rm -f \"\$tmp\"' EXIT; " +
                "printf '%s' " + quote(script) + " > \"\$tmp\"; chmod 700 \"\$tmp\"; mv -f \"\$tmp\" $BOOT")
        } else {
            execute("set -eu; $guard; rm -f $BOOT")
        }
        Settings.rootBootEnabled = enabled
        Settings.dataStore.flush()
    }

    suspend fun inspectEnhancement(context: Context): String = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val daemon = File(context.applicationInfo.nativeLibraryDir, "libasteriskd.so")
        val output = execute("/system/bin/toybox timeout -s TERM -k 2 5 " + quote(daemon.absolutePath) + " enhancement-info").joinToString("\n")
        if (output == "AE_UNAVAILABLE") return@withContext "AsteriskEnhance unavailable (install / reboot required)"
        check(output.startsWith("AE_INFO 1\n") && output.length <= 512) { "Unexpected DNS module response" }
        output
    }

    suspend fun installEnhancement(context: Context) = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val archive = File.createTempFile("asterisk-enhance-", ".zip", context.cacheDir)
        try {
            context.assets.open("enhance/asterisk-enhance.zip").use { input ->
                archive.outputStream().use { input.copyTo(it) }
            }
            val manager = execute("if [ -x /data/adb/apd ]; then echo apatch; " +
                "elif [ -x /data/adb/ksud ]; then echo ksu; elif command -v magisk >/dev/null 2>&1 && magisk -V >/dev/null 2>&1; then echo magisk; else echo unsupported; fi").joinToString("").trim()
            val cli = when (manager) {
                "apatch" -> "/data/adb/apd module install"
                "ksu" -> "/data/adb/ksud module install"
                "magisk" -> "magisk --install-module"
                else -> error("Unsupported root manager")
            }
            // The installer itself checks Zygisk Next and ABI. Never install
            // Zygisk Next, enable another module or reboot automatically.
            execute("set -e; [ -d /data/adb/modules/zygisksu ]; /system/bin/toybox timeout -s TERM -k 5 120 $cli " + quote(archive.absolutePath))
        } finally {
            archive.delete()
        }
    }
}
}((n+1))
                    [ "\$n" -lt 300 ] || exit 0
                    sleep 2
                  done
                  am start-foreground-service --user 0 -n ${quote(component)} --ez syj_boot true >/dev/null 2>&1
                ) &
            """.trimIndent() + "\n"
            execute("set -eu; mkdir -p /data/adb/service.d; $guard; umask 077; " +
                "tmp=\$(mktemp /data/adb/service.d/.syj-XXXXXX); trap 'rm -f \"\$tmp\"' EXIT; " +
                "printf '%s' " + quote(script) + " > \"\$tmp\"; chmod 700 \"\$tmp\"; mv -f \"\$tmp\" $BOOT")
        } else {
            execute("set -eu; $guard; rm -f $BOOT")
        }
        Settings.rootBootEnabled = enabled
        Settings.dataStore.flush()
    }

    suspend fun inspectEnhancement(context: Context): String = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val daemon = File(context.applicationInfo.nativeLibraryDir, "libasteriskd.so")
        val output = execute("/system/bin/toybox timeout -s TERM -k 2 5 " + quote(daemon.absolutePath) + " enhancement-info").joinToString("\n")
        if (output == "AE_UNAVAILABLE") return@withContext "AsteriskEnhance unavailable (install / reboot required)"
        check(output.startsWith("AE_INFO 1\n") && output.length <= 512) { "Unexpected DNS module response" }
        output
    }

    suspend fun installEnhancement(context: Context) = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val archive = File.createTempFile("asterisk-enhance-", ".zip", context.cacheDir)
        try {
            context.assets.open("enhance/asterisk-enhance.zip").use { input ->
                archive.outputStream().use { input.copyTo(it) }
            }
            val manager = execute("if [ -x /data/adb/apd ]; then echo apatch; " +
                "elif [ -x /data/adb/ksud ]; then echo ksu; elif command -v magisk >/dev/null 2>&1 && magisk -V >/dev/null 2>&1; then echo magisk; else echo unsupported; fi").joinToString("").trim()
            val cli = when (manager) {
                "apatch" -> "/data/adb/apd module install"
                "ksu" -> "/data/adb/ksud module install"
                "magisk" -> "magisk --install-module"
                else -> error("Unsupported root manager")
            }
            // The installer itself checks Zygisk Next and ABI. Never install
            // Zygisk Next, enable another module or reboot automatically.
            execute("set -e; [ -d /data/adb/modules/zygisksu ]; /system/bin/toybox timeout -s TERM -k 5 120 $cli " + quote(archive.absolutePath))
        } finally {
            archive.delete()
        }
    }
}
}(getprop sys.boot_completed)" != 1 ] || ! am get-started-user-state 0 2>/dev/null | grep -q RUNNING_UNLOCKED; do
                    n=${'
                    [ "\$n" -lt 300 ] || exit 0
                    sleep 2
                  done
                  am start-foreground-service --user 0 -n ${quote(component)} --ez syj_boot true >/dev/null 2>&1
                ) &
            """.trimIndent() + "\n"
            execute("set -eu; mkdir -p /data/adb/service.d; $guard; umask 077; " +
                "tmp=\$(mktemp /data/adb/service.d/.syj-XXXXXX); trap 'rm -f \"\$tmp\"' EXIT; " +
                "printf '%s' " + quote(script) + " > \"\$tmp\"; chmod 700 \"\$tmp\"; mv -f \"\$tmp\" $BOOT")
        } else {
            execute("set -eu; $guard; rm -f $BOOT")
        }
        Settings.rootBootEnabled = enabled
        Settings.dataStore.flush()
    }

    suspend fun inspectEnhancement(context: Context): String = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val daemon = File(context.applicationInfo.nativeLibraryDir, "libasteriskd.so")
        val output = execute("/system/bin/toybox timeout -s TERM -k 2 5 " + quote(daemon.absolutePath) + " enhancement-info").joinToString("\n")
        if (output == "AE_UNAVAILABLE") return@withContext "AsteriskEnhance unavailable (install / reboot required)"
        check(output.startsWith("AE_INFO 1\n") && output.length <= 512) { "Unexpected DNS module response" }
        output
    }

    suspend fun installEnhancement(context: Context) = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val archive = File.createTempFile("asterisk-enhance-", ".zip", context.cacheDir)
        try {
            context.assets.open("enhance/asterisk-enhance.zip").use { input ->
                archive.outputStream().use { input.copyTo(it) }
            }
            val manager = execute("if [ -x /data/adb/apd ]; then echo apatch; " +
                "elif [ -x /data/adb/ksud ]; then echo ksu; elif command -v magisk >/dev/null 2>&1 && magisk -V >/dev/null 2>&1; then echo magisk; else echo unsupported; fi").joinToString("").trim()
            val cli = when (manager) {
                "apatch" -> "/data/adb/apd module install"
                "ksu" -> "/data/adb/ksud module install"
                "magisk" -> "magisk --install-module"
                else -> error("Unsupported root manager")
            }
            // The installer itself checks Zygisk Next and ABI. Never install
            // Zygisk Next, enable another module or reboot automatically.
            execute("set -e; [ -d /data/adb/modules/zygisksu ]; /system/bin/toybox timeout -s TERM -k 5 120 $cli " + quote(archive.absolutePath))
        } finally {
            archive.delete()
        }
    }
}
}((n+1))
                    [ "\$n" -lt 300 ] || exit 0
                    sleep 2
                  done
                  am start-foreground-service --user 0 -n ${quote(component)} --ez syj_boot true >/dev/null 2>&1
                ) &
            """.trimIndent() + "\n"
            execute("set -eu; mkdir -p /data/adb/service.d; $guard; umask 077; " +
                "tmp=\$(mktemp /data/adb/service.d/.syj-XXXXXX); trap 'rm -f \"\$tmp\"' EXIT; " +
                "printf '%s' " + quote(script) + " > \"\$tmp\"; chmod 700 \"\$tmp\"; mv -f \"\$tmp\" $BOOT")
        } else {
            execute("set -eu; $guard; rm -f $BOOT")
        }
        Settings.rootBootEnabled = enabled
        Settings.dataStore.flush()
    }

    suspend fun inspectEnhancement(context: Context): String = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val daemon = File(context.applicationInfo.nativeLibraryDir, "libasteriskd.so")
        val output = execute("/system/bin/toybox timeout -s TERM -k 2 5 " + quote(daemon.absolutePath) + " enhancement-info").joinToString("\n")
        if (output == "AE_UNAVAILABLE") return@withContext "AsteriskEnhance unavailable (install / reboot required)"
        check(output.startsWith("AE_INFO 1\n") && output.length <= 512) { "Unexpected DNS module response" }
        output
    }

    suspend fun installEnhancement(context: Context) = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val archive = File.createTempFile("asterisk-enhance-", ".zip", context.cacheDir)
        try {
            context.assets.open("enhance/asterisk-enhance.zip").use { input ->
                archive.outputStream().use { input.copyTo(it) }
            }
            val manager = execute("if [ -x /data/adb/apd ]; then echo apatch; " +
                "elif [ -x /data/adb/ksud ]; then echo ksu; elif command -v magisk >/dev/null 2>&1 && magisk -V >/dev/null 2>&1; then echo magisk; else echo unsupported; fi").joinToString("").trim()
            val cli = when (manager) {
                "apatch" -> "/data/adb/apd module install"
                "ksu" -> "/data/adb/ksud module install"
                "magisk" -> "magisk --install-module"
                else -> error("Unsupported root manager")
            }
            // The installer itself checks Zygisk Next and ABI. Never install
            // Zygisk Next, enable another module or reboot automatically.
            execute("set -e; [ -d /data/adb/modules/zygisksu ]; /system/bin/toybox timeout -s TERM -k 5 120 $cli " + quote(archive.absolutePath))
        } finally {
            archive.delete()
        }
    }
}
}n" -lt 300 ] || exit 0
                    sleep 2
                  done
                  am start-foreground-service --user 0 -n ${quote(component)} --ez syj_boot true >/dev/null 2>&1
                ) &
            """.trimIndent() + "\n"
            execute("set -eu; mkdir -p /data/adb/service.d; $guard; umask 077; " +
                "tmp=\$(mktemp /data/adb/service.d/.syj-XXXXXX); trap 'rm -f \"\$tmp\"' EXIT; " +
                "printf '%s' " + quote(script) + " > \"\$tmp\"; chmod 700 \"\$tmp\"; mv -f \"\$tmp\" $BOOT")
        } else {
            execute("set -eu; $guard; rm -f $BOOT")
        }
        Settings.rootBootEnabled = enabled
        Settings.dataStore.flush()
    }

    suspend fun inspectEnhancement(context: Context): String = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val daemon = File(context.applicationInfo.nativeLibraryDir, "libasteriskd.so")
        val output = execute("/system/bin/toybox timeout -s TERM -k 2 5 " + quote(daemon.absolutePath) + " enhancement-info").joinToString("\n")
        if (output == "AE_UNAVAILABLE") return@withContext "AsteriskEnhance unavailable (install / reboot required)"
        check(output.startsWith("AE_INFO 1\n") && output.length <= 512) { "Unexpected DNS module response" }
        output
    }

    suspend fun installEnhancement(context: Context) = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val archive = File.createTempFile("asterisk-enhance-", ".zip", context.cacheDir)
        try {
            context.assets.open("enhance/asterisk-enhance.zip").use { input ->
                archive.outputStream().use { input.copyTo(it) }
            }
            val manager = execute("if [ -x /data/adb/apd ]; then echo apatch; " +
                "elif [ -x /data/adb/ksud ]; then echo ksu; elif command -v magisk >/dev/null 2>&1 && magisk -V >/dev/null 2>&1; then echo magisk; else echo unsupported; fi").joinToString("").trim()
            val cli = when (manager) {
                "apatch" -> "/data/adb/apd module install"
                "ksu" -> "/data/adb/ksud module install"
                "magisk" -> "magisk --install-module"
                else -> error("Unsupported root manager")
            }
            // The installer itself checks Zygisk Next and ABI. Never install
            // Zygisk Next, enable another module or reboot automatically.
            execute("set -e; [ -d /data/adb/modules/zygisksu ]; /system/bin/toybox timeout -s TERM -k 5 120 $cli " + quote(archive.absolutePath))
        } finally {
            archive.delete()
        }
    }
}
}(getprop sys.boot_completed)" != 1 ] || ! am get-started-user-state 0 2>/dev/null | grep -q RUNNING_UNLOCKED; do
                    n=\$((n+1))
                    [ "${'" -lt 300 ] || exit 0
                    sleep 2
                  done
                  am start-foreground-service --user 0 -n ${quote(component)} --ez syj_boot true >/dev/null 2>&1
                ) &
            """.trimIndent() + "\n"
            execute("set -eu; mkdir -p /data/adb/service.d; $guard; umask 077; " +
                "tmp=\$(mktemp /data/adb/service.d/.syj-XXXXXX); trap 'rm -f \"\$tmp\"' EXIT; " +
                "printf '%s' " + quote(script) + " > \"\$tmp\"; chmod 700 \"\$tmp\"; mv -f \"\$tmp\" $BOOT")
        } else {
            execute("set -eu; $guard; rm -f $BOOT")
        }
        Settings.rootBootEnabled = enabled
        Settings.dataStore.flush()
    }

    suspend fun inspectEnhancement(context: Context): String = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val daemon = File(context.applicationInfo.nativeLibraryDir, "libasteriskd.so")
        val output = execute("/system/bin/toybox timeout -s TERM -k 2 5 " + quote(daemon.absolutePath) + " enhancement-info").joinToString("\n")
        if (output == "AE_UNAVAILABLE") return@withContext "AsteriskEnhance unavailable (install / reboot required)"
        check(output.startsWith("AE_INFO 1\n") && output.length <= 512) { "Unexpected DNS module response" }
        output
    }

    suspend fun installEnhancement(context: Context) = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val archive = File.createTempFile("asterisk-enhance-", ".zip", context.cacheDir)
        try {
            context.assets.open("enhance/asterisk-enhance.zip").use { input ->
                archive.outputStream().use { input.copyTo(it) }
            }
            val manager = execute("if [ -x /data/adb/apd ]; then echo apatch; " +
                "elif [ -x /data/adb/ksud ]; then echo ksu; elif command -v magisk >/dev/null 2>&1 && magisk -V >/dev/null 2>&1; then echo magisk; else echo unsupported; fi").joinToString("").trim()
            val cli = when (manager) {
                "apatch" -> "/data/adb/apd module install"
                "ksu" -> "/data/adb/ksud module install"
                "magisk" -> "magisk --install-module"
                else -> error("Unsupported root manager")
            }
            // The installer itself checks Zygisk Next and ABI. Never install
            // Zygisk Next, enable another module or reboot automatically.
            execute("set -e; [ -d /data/adb/modules/zygisksu ]; /system/bin/toybox timeout -s TERM -k 5 120 $cli " + quote(archive.absolutePath))
        } finally {
            archive.delete()
        }
    }
}
}((n+1))
                    [ "\$n" -lt 300 ] || exit 0
                    sleep 2
                  done
                  am start-foreground-service --user 0 -n ${quote(component)} --ez syj_boot true >/dev/null 2>&1
                ) &
            """.trimIndent() + "\n"
            execute("set -eu; mkdir -p /data/adb/service.d; $guard; umask 077; " +
                "tmp=\$(mktemp /data/adb/service.d/.syj-XXXXXX); trap 'rm -f \"\$tmp\"' EXIT; " +
                "printf '%s' " + quote(script) + " > \"\$tmp\"; chmod 700 \"\$tmp\"; mv -f \"\$tmp\" $BOOT")
        } else {
            execute("set -eu; $guard; rm -f $BOOT")
        }
        Settings.rootBootEnabled = enabled
        Settings.dataStore.flush()
    }

    suspend fun inspectEnhancement(context: Context): String = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val daemon = File(context.applicationInfo.nativeLibraryDir, "libasteriskd.so")
        val output = execute("/system/bin/toybox timeout -s TERM -k 2 5 " + quote(daemon.absolutePath) + " enhancement-info").joinToString("\n")
        if (output == "AE_UNAVAILABLE") return@withContext "AsteriskEnhance unavailable (install / reboot required)"
        check(output.startsWith("AE_INFO 1\n") && output.length <= 512) { "Unexpected DNS module response" }
        output
    }

    suspend fun installEnhancement(context: Context) = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val archive = File.createTempFile("asterisk-enhance-", ".zip", context.cacheDir)
        try {
            context.assets.open("enhance/asterisk-enhance.zip").use { input ->
                archive.outputStream().use { input.copyTo(it) }
            }
            val manager = execute("if [ -x /data/adb/apd ]; then echo apatch; " +
                "elif [ -x /data/adb/ksud ]; then echo ksu; elif command -v magisk >/dev/null 2>&1 && magisk -V >/dev/null 2>&1; then echo magisk; else echo unsupported; fi").joinToString("").trim()
            val cli = when (manager) {
                "apatch" -> "/data/adb/apd module install"
                "ksu" -> "/data/adb/ksud module install"
                "magisk" -> "magisk --install-module"
                else -> error("Unsupported root manager")
            }
            // The installer itself checks Zygisk Next and ABI. Never install
            // Zygisk Next, enable another module or reboot automatically.
            execute("set -e; [ -d /data/adb/modules/zygisksu ]; /system/bin/toybox timeout -s TERM -k 5 120 $cli " + quote(archive.absolutePath))
        } finally {
            archive.delete()
        }
    }
}
}(getprop sys.boot_completed)" != 1 ] || ! am get-started-user-state 0 2>/dev/null | grep -q RUNNING_UNLOCKED; do
                    n=${'
                    [ "\$n" -lt 300 ] || exit 0
                    sleep 2
                  done
                  am start-foreground-service --user 0 -n ${quote(component)} --ez syj_boot true >/dev/null 2>&1
                ) &
            """.trimIndent() + "\n"
            execute("set -eu; mkdir -p /data/adb/service.d; $guard; umask 077; " +
                "tmp=\$(mktemp /data/adb/service.d/.syj-XXXXXX); trap 'rm -f \"\$tmp\"' EXIT; " +
                "printf '%s' " + quote(script) + " > \"\$tmp\"; chmod 700 \"\$tmp\"; mv -f \"\$tmp\" $BOOT")
        } else {
            execute("set -eu; $guard; rm -f $BOOT")
        }
        Settings.rootBootEnabled = enabled
        Settings.dataStore.flush()
    }

    suspend fun inspectEnhancement(context: Context): String = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val daemon = File(context.applicationInfo.nativeLibraryDir, "libasteriskd.so")
        val output = execute("/system/bin/toybox timeout -s TERM -k 2 5 " + quote(daemon.absolutePath) + " enhancement-info").joinToString("\n")
        if (output == "AE_UNAVAILABLE") return@withContext "AsteriskEnhance unavailable (install / reboot required)"
        check(output.startsWith("AE_INFO 1\n") && output.length <= 512) { "Unexpected DNS module response" }
        output
    }

    suspend fun installEnhancement(context: Context) = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val archive = File.createTempFile("asterisk-enhance-", ".zip", context.cacheDir)
        try {
            context.assets.open("enhance/asterisk-enhance.zip").use { input ->
                archive.outputStream().use { input.copyTo(it) }
            }
            val manager = execute("if [ -x /data/adb/apd ]; then echo apatch; " +
                "elif [ -x /data/adb/ksud ]; then echo ksu; elif command -v magisk >/dev/null 2>&1 && magisk -V >/dev/null 2>&1; then echo magisk; else echo unsupported; fi").joinToString("").trim()
            val cli = when (manager) {
                "apatch" -> "/data/adb/apd module install"
                "ksu" -> "/data/adb/ksud module install"
                "magisk" -> "magisk --install-module"
                else -> error("Unsupported root manager")
            }
            // The installer itself checks Zygisk Next and ABI. Never install
            // Zygisk Next, enable another module or reboot automatically.
            execute("set -e; [ -d /data/adb/modules/zygisksu ]; /system/bin/toybox timeout -s TERM -k 5 120 $cli " + quote(archive.absolutePath))
        } finally {
            archive.delete()
        }
    }
}
}((n+1))
                    [ "\$n" -lt 300 ] || exit 0
                    sleep 2
                  done
                  am start-foreground-service --user 0 -n ${quote(component)} --ez syj_boot true >/dev/null 2>&1
                ) &
            """.trimIndent() + "\n"
            execute("set -eu; mkdir -p /data/adb/service.d; $guard; umask 077; " +
                "tmp=\$(mktemp /data/adb/service.d/.syj-XXXXXX); trap 'rm -f \"\$tmp\"' EXIT; " +
                "printf '%s' " + quote(script) + " > \"\$tmp\"; chmod 700 \"\$tmp\"; mv -f \"\$tmp\" $BOOT")
        } else {
            execute("set -eu; $guard; rm -f $BOOT")
        }
        Settings.rootBootEnabled = enabled
        Settings.dataStore.flush()
    }

    suspend fun inspectEnhancement(context: Context): String = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val daemon = File(context.applicationInfo.nativeLibraryDir, "libasteriskd.so")
        val output = execute("/system/bin/toybox timeout -s TERM -k 2 5 " + quote(daemon.absolutePath) + " enhancement-info").joinToString("\n")
        if (output == "AE_UNAVAILABLE") return@withContext "AsteriskEnhance unavailable (install / reboot required)"
        check(output.startsWith("AE_INFO 1\n") && output.length <= 512) { "Unexpected DNS module response" }
        output
    }

    suspend fun installEnhancement(context: Context) = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val archive = File.createTempFile("asterisk-enhance-", ".zip", context.cacheDir)
        try {
            context.assets.open("enhance/asterisk-enhance.zip").use { input ->
                archive.outputStream().use { input.copyTo(it) }
            }
            val manager = execute("if [ -x /data/adb/apd ]; then echo apatch; " +
                "elif [ -x /data/adb/ksud ]; then echo ksu; elif command -v magisk >/dev/null 2>&1 && magisk -V >/dev/null 2>&1; then echo magisk; else echo unsupported; fi").joinToString("").trim()
            val cli = when (manager) {
                "apatch" -> "/data/adb/apd module install"
                "ksu" -> "/data/adb/ksud module install"
                "magisk" -> "magisk --install-module"
                else -> error("Unsupported root manager")
            }
            // The installer itself checks Zygisk Next and ABI. Never install
            // Zygisk Next, enable another module or reboot automatically.
            execute("set -e; [ -d /data/adb/modules/zygisksu ]; /system/bin/toybox timeout -s TERM -k 5 120 $cli " + quote(archive.absolutePath))
        } finally {
            archive.delete()
        }
    }
}
}n" -lt 300 ] || exit 0
                    sleep 2
                  done
                  am start-foreground-service --user 0 -n ${quote(component)} --ez syj_boot true >/dev/null 2>&1
                ) &
            """.trimIndent() + "\n"
            execute("set -eu; mkdir -p /data/adb/service.d; $guard; umask 077; " +
                "tmp=\$(mktemp /data/adb/service.d/.syj-XXXXXX); trap 'rm -f \"\$tmp\"' EXIT; " +
                "printf '%s' " + quote(script) + " > \"\$tmp\"; chmod 700 \"\$tmp\"; mv -f \"\$tmp\" $BOOT")
        } else {
            execute("set -eu; $guard; rm -f $BOOT")
        }
        Settings.rootBootEnabled = enabled
        Settings.dataStore.flush()
    }

    suspend fun inspectEnhancement(context: Context): String = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val daemon = File(context.applicationInfo.nativeLibraryDir, "libasteriskd.so")
        val output = execute("/system/bin/toybox timeout -s TERM -k 2 5 " + quote(daemon.absolutePath) + " enhancement-info").joinToString("\n")
        if (output == "AE_UNAVAILABLE") return@withContext "AsteriskEnhance unavailable (install / reboot required)"
        check(output.startsWith("AE_INFO 1\n") && output.length <= 512) { "Unexpected DNS module response" }
        output
    }

    suspend fun installEnhancement(context: Context) = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val archive = File.createTempFile("asterisk-enhance-", ".zip", context.cacheDir)
        try {
            context.assets.open("enhance/asterisk-enhance.zip").use { input ->
                archive.outputStream().use { input.copyTo(it) }
            }
            val manager = execute("if [ -x /data/adb/apd ]; then echo apatch; " +
                "elif [ -x /data/adb/ksud ]; then echo ksu; elif command -v magisk >/dev/null 2>&1 && magisk -V >/dev/null 2>&1; then echo magisk; else echo unsupported; fi").joinToString("").trim()
            val cli = when (manager) {
                "apatch" -> "/data/adb/apd module install"
                "ksu" -> "/data/adb/ksud module install"
                "magisk" -> "magisk --install-module"
                else -> error("Unsupported root manager")
            }
            // The installer itself checks Zygisk Next and ABI. Never install
            // Zygisk Next, enable another module or reboot automatically.
            execute("set -e; [ -d /data/adb/modules/zygisksu ]; /system/bin/toybox timeout -s TERM -k 5 120 $cli " + quote(archive.absolutePath))
        } finally {
            archive.delete()
        }
    }
}
}((n+1))
                    [ "${'" -lt 300 ] || exit 0
                    sleep 2
                  done
                  am start-foreground-service --user 0 -n ${quote(component)} --ez syj_boot true >/dev/null 2>&1
                ) &
            """.trimIndent() + "\n"
            execute("set -eu; mkdir -p /data/adb/service.d; $guard; umask 077; " +
                "tmp=\$(mktemp /data/adb/service.d/.syj-XXXXXX); trap 'rm -f \"\$tmp\"' EXIT; " +
                "printf '%s' " + quote(script) + " > \"\$tmp\"; chmod 700 \"\$tmp\"; mv -f \"\$tmp\" $BOOT")
        } else {
            execute("set -eu; $guard; rm -f $BOOT")
        }
        Settings.rootBootEnabled = enabled
        Settings.dataStore.flush()
    }

    suspend fun inspectEnhancement(context: Context): String = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val daemon = File(context.applicationInfo.nativeLibraryDir, "libasteriskd.so")
        val output = execute("/system/bin/toybox timeout -s TERM -k 2 5 " + quote(daemon.absolutePath) + " enhancement-info").joinToString("\n")
        if (output == "AE_UNAVAILABLE") return@withContext "AsteriskEnhance unavailable (install / reboot required)"
        check(output.startsWith("AE_INFO 1\n") && output.length <= 512) { "Unexpected DNS module response" }
        output
    }

    suspend fun installEnhancement(context: Context) = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val archive = File.createTempFile("asterisk-enhance-", ".zip", context.cacheDir)
        try {
            context.assets.open("enhance/asterisk-enhance.zip").use { input ->
                archive.outputStream().use { input.copyTo(it) }
            }
            val manager = execute("if [ -x /data/adb/apd ]; then echo apatch; " +
                "elif [ -x /data/adb/ksud ]; then echo ksu; elif command -v magisk >/dev/null 2>&1 && magisk -V >/dev/null 2>&1; then echo magisk; else echo unsupported; fi").joinToString("").trim()
            val cli = when (manager) {
                "apatch" -> "/data/adb/apd module install"
                "ksu" -> "/data/adb/ksud module install"
                "magisk" -> "magisk --install-module"
                else -> error("Unsupported root manager")
            }
            // The installer itself checks Zygisk Next and ABI. Never install
            // Zygisk Next, enable another module or reboot automatically.
            execute("set -e; [ -d /data/adb/modules/zygisksu ]; /system/bin/toybox timeout -s TERM -k 5 120 $cli " + quote(archive.absolutePath))
        } finally {
            archive.delete()
        }
    }
}
}(getprop sys.boot_completed)" != 1 ] || ! am get-started-user-state 0 2>/dev/null | grep -q RUNNING_UNLOCKED; do
                    n=${'
                    [ "\$n" -lt 300 ] || exit 0
                    sleep 2
                  done
                  am start-foreground-service --user 0 -n ${quote(component)} --ez syj_boot true >/dev/null 2>&1
                ) &
            """.trimIndent() + "\n"
            execute("set -eu; mkdir -p /data/adb/service.d; $guard; umask 077; " +
                "tmp=\$(mktemp /data/adb/service.d/.syj-XXXXXX); trap 'rm -f \"\$tmp\"' EXIT; " +
                "printf '%s' " + quote(script) + " > \"\$tmp\"; chmod 700 \"\$tmp\"; mv -f \"\$tmp\" $BOOT")
        } else {
            execute("set -eu; $guard; rm -f $BOOT")
        }
        Settings.rootBootEnabled = enabled
        Settings.dataStore.flush()
    }

    suspend fun inspectEnhancement(context: Context): String = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val daemon = File(context.applicationInfo.nativeLibraryDir, "libasteriskd.so")
        val output = execute("/system/bin/toybox timeout -s TERM -k 2 5 " + quote(daemon.absolutePath) + " enhancement-info").joinToString("\n")
        if (output == "AE_UNAVAILABLE") return@withContext "AsteriskEnhance unavailable (install / reboot required)"
        check(output.startsWith("AE_INFO 1\n") && output.length <= 512) { "Unexpected DNS module response" }
        output
    }

    suspend fun installEnhancement(context: Context) = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val archive = File.createTempFile("asterisk-enhance-", ".zip", context.cacheDir)
        try {
            context.assets.open("enhance/asterisk-enhance.zip").use { input ->
                archive.outputStream().use { input.copyTo(it) }
            }
            val manager = execute("if [ -x /data/adb/apd ]; then echo apatch; " +
                "elif [ -x /data/adb/ksud ]; then echo ksu; elif command -v magisk >/dev/null 2>&1 && magisk -V >/dev/null 2>&1; then echo magisk; else echo unsupported; fi").joinToString("").trim()
            val cli = when (manager) {
                "apatch" -> "/data/adb/apd module install"
                "ksu" -> "/data/adb/ksud module install"
                "magisk" -> "magisk --install-module"
                else -> error("Unsupported root manager")
            }
            // The installer itself checks Zygisk Next and ABI. Never install
            // Zygisk Next, enable another module or reboot automatically.
            execute("set -e; [ -d /data/adb/modules/zygisksu ]; /system/bin/toybox timeout -s TERM -k 5 120 $cli " + quote(archive.absolutePath))
        } finally {
            archive.delete()
        }
    }
}
}((n+1))
                    [ "\$n" -lt 300 ] || exit 0
                    sleep 2
                  done
                  am start-foreground-service --user 0 -n ${quote(component)} --ez syj_boot true >/dev/null 2>&1
                ) &
            """.trimIndent() + "\n"
            execute("set -eu; mkdir -p /data/adb/service.d; $guard; umask 077; " +
                "tmp=\$(mktemp /data/adb/service.d/.syj-XXXXXX); trap 'rm -f \"\$tmp\"' EXIT; " +
                "printf '%s' " + quote(script) + " > \"\$tmp\"; chmod 700 \"\$tmp\"; mv -f \"\$tmp\" $BOOT")
        } else {
            execute("set -eu; $guard; rm -f $BOOT")
        }
        Settings.rootBootEnabled = enabled
        Settings.dataStore.flush()
    }

    suspend fun inspectEnhancement(context: Context): String = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val daemon = File(context.applicationInfo.nativeLibraryDir, "libasteriskd.so")
        val output = execute("/system/bin/toybox timeout -s TERM -k 2 5 " + quote(daemon.absolutePath) + " enhancement-info").joinToString("\n")
        if (output == "AE_UNAVAILABLE") return@withContext "AsteriskEnhance unavailable (install / reboot required)"
        check(output.startsWith("AE_INFO 1\n") && output.length <= 512) { "Unexpected DNS module response" }
        output
    }

    suspend fun installEnhancement(context: Context) = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val archive = File.createTempFile("asterisk-enhance-", ".zip", context.cacheDir)
        try {
            context.assets.open("enhance/asterisk-enhance.zip").use { input ->
                archive.outputStream().use { input.copyTo(it) }
            }
            val manager = execute("if [ -x /data/adb/apd ]; then echo apatch; " +
                "elif [ -x /data/adb/ksud ]; then echo ksu; elif command -v magisk >/dev/null 2>&1 && magisk -V >/dev/null 2>&1; then echo magisk; else echo unsupported; fi").joinToString("").trim()
            val cli = when (manager) {
                "apatch" -> "/data/adb/apd module install"
                "ksu" -> "/data/adb/ksud module install"
                "magisk" -> "magisk --install-module"
                else -> error("Unsupported root manager")
            }
            // The installer itself checks Zygisk Next and ABI. Never install
            // Zygisk Next, enable another module or reboot automatically.
            execute("set -e; [ -d /data/adb/modules/zygisksu ]; /system/bin/toybox timeout -s TERM -k 5 120 $cli " + quote(archive.absolutePath))
        } finally {
            archive.delete()
        }
    }
}
}n" -lt 300 ] || exit 0
                    sleep 2
                  done
                  am start-foreground-service --user 0 -n ${quote(component)} --ez syj_boot true >/dev/null 2>&1
                ) &
            """.trimIndent() + "\n"
            execute("set -eu; mkdir -p /data/adb/service.d; $guard; umask 077; " +
                "tmp=\$(mktemp /data/adb/service.d/.syj-XXXXXX); trap 'rm -f \"\$tmp\"' EXIT; " +
                "printf '%s' " + quote(script) + " > \"\$tmp\"; chmod 700 \"\$tmp\"; mv -f \"\$tmp\" $BOOT")
        } else {
            execute("set -eu; $guard; rm -f $BOOT")
        }
        Settings.rootBootEnabled = enabled
        Settings.dataStore.flush()
    }

    suspend fun inspectEnhancement(context: Context): String = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val daemon = File(context.applicationInfo.nativeLibraryDir, "libasteriskd.so")
        val output = execute("/system/bin/toybox timeout -s TERM -k 2 5 " + quote(daemon.absolutePath) + " enhancement-info").joinToString("\n")
        if (output == "AE_UNAVAILABLE") return@withContext "AsteriskEnhance unavailable (install / reboot required)"
        check(output.startsWith("AE_INFO 1\n") && output.length <= 512) { "Unexpected DNS module response" }
        output
    }

    suspend fun installEnhancement(context: Context) = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val archive = File.createTempFile("asterisk-enhance-", ".zip", context.cacheDir)
        try {
            context.assets.open("enhance/asterisk-enhance.zip").use { input ->
                archive.outputStream().use { input.copyTo(it) }
            }
            val manager = execute("if [ -x /data/adb/apd ]; then echo apatch; " +
                "elif [ -x /data/adb/ksud ]; then echo ksu; elif command -v magisk >/dev/null 2>&1 && magisk -V >/dev/null 2>&1; then echo magisk; else echo unsupported; fi").joinToString("").trim()
            val cli = when (manager) {
                "apatch" -> "/data/adb/apd module install"
                "ksu" -> "/data/adb/ksud module install"
                "magisk" -> "magisk --install-module"
                else -> error("Unsupported root manager")
            }
            // The installer itself checks Zygisk Next and ABI. Never install
            // Zygisk Next, enable another module or reboot automatically.
            execute("set -e; [ -d /data/adb/modules/zygisksu ]; /system/bin/toybox timeout -s TERM -k 5 120 $cli " + quote(archive.absolutePath))
        } finally {
            archive.delete()
        }
    }
}
}(getprop sys.boot_completed)" != 1 ] || ! am get-started-user-state 0 2>/dev/null | grep -q RUNNING_UNLOCKED; do
                    n=${'
                    [ "${'" -lt 300 ] || exit 0
                    sleep 2
                  done
                  am start-foreground-service --user 0 -n ${quote(component)} --ez syj_boot true >/dev/null 2>&1
                ) &
            """.trimIndent() + "\n"
            execute("set -eu; mkdir -p /data/adb/service.d; $guard; umask 077; " +
                "tmp=\$(mktemp /data/adb/service.d/.syj-XXXXXX); trap 'rm -f \"\$tmp\"' EXIT; " +
                "printf '%s' " + quote(script) + " > \"\$tmp\"; chmod 700 \"\$tmp\"; mv -f \"\$tmp\" $BOOT")
        } else {
            execute("set -eu; $guard; rm -f $BOOT")
        }
        Settings.rootBootEnabled = enabled
        Settings.dataStore.flush()
    }

    suspend fun inspectEnhancement(context: Context): String = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val daemon = File(context.applicationInfo.nativeLibraryDir, "libasteriskd.so")
        val output = execute("/system/bin/toybox timeout -s TERM -k 2 5 " + quote(daemon.absolutePath) + " enhancement-info").joinToString("\n")
        if (output == "AE_UNAVAILABLE") return@withContext "AsteriskEnhance unavailable (install / reboot required)"
        check(output.startsWith("AE_INFO 1\n") && output.length <= 512) { "Unexpected DNS module response" }
        output
    }

    suspend fun installEnhancement(context: Context) = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val archive = File.createTempFile("asterisk-enhance-", ".zip", context.cacheDir)
        try {
            context.assets.open("enhance/asterisk-enhance.zip").use { input ->
                archive.outputStream().use { input.copyTo(it) }
            }
            val manager = execute("if [ -x /data/adb/apd ]; then echo apatch; " +
                "elif [ -x /data/adb/ksud ]; then echo ksu; elif command -v magisk >/dev/null 2>&1 && magisk -V >/dev/null 2>&1; then echo magisk; else echo unsupported; fi").joinToString("").trim()
            val cli = when (manager) {
                "apatch" -> "/data/adb/apd module install"
                "ksu" -> "/data/adb/ksud module install"
                "magisk" -> "magisk --install-module"
                else -> error("Unsupported root manager")
            }
            // The installer itself checks Zygisk Next and ABI. Never install
            // Zygisk Next, enable another module or reboot automatically.
            execute("set -e; [ -d /data/adb/modules/zygisksu ]; /system/bin/toybox timeout -s TERM -k 5 120 $cli " + quote(archive.absolutePath))
        } finally {
            archive.delete()
        }
    }
}
}((n+1))
                    [ "\$n" -lt 300 ] || exit 0
                    sleep 2
                  done
                  am start-foreground-service --user 0 -n ${quote(component)} --ez syj_boot true >/dev/null 2>&1
                ) &
            """.trimIndent() + "\n"
            execute("set -eu; mkdir -p /data/adb/service.d; $guard; umask 077; " +
                "tmp=\$(mktemp /data/adb/service.d/.syj-XXXXXX); trap 'rm -f \"\$tmp\"' EXIT; " +
                "printf '%s' " + quote(script) + " > \"\$tmp\"; chmod 700 \"\$tmp\"; mv -f \"\$tmp\" $BOOT")
        } else {
            execute("set -eu; $guard; rm -f $BOOT")
        }
        Settings.rootBootEnabled = enabled
        Settings.dataStore.flush()
    }

    suspend fun inspectEnhancement(context: Context): String = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val daemon = File(context.applicationInfo.nativeLibraryDir, "libasteriskd.so")
        val output = execute("/system/bin/toybox timeout -s TERM -k 2 5 " + quote(daemon.absolutePath) + " enhancement-info").joinToString("\n")
        if (output == "AE_UNAVAILABLE") return@withContext "AsteriskEnhance unavailable (install / reboot required)"
        check(output.startsWith("AE_INFO 1\n") && output.length <= 512) { "Unexpected DNS module response" }
        output
    }

    suspend fun installEnhancement(context: Context) = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val archive = File.createTempFile("asterisk-enhance-", ".zip", context.cacheDir)
        try {
            context.assets.open("enhance/asterisk-enhance.zip").use { input ->
                archive.outputStream().use { input.copyTo(it) }
            }
            val manager = execute("if [ -x /data/adb/apd ]; then echo apatch; " +
                "elif [ -x /data/adb/ksud ]; then echo ksu; elif command -v magisk >/dev/null 2>&1 && magisk -V >/dev/null 2>&1; then echo magisk; else echo unsupported; fi").joinToString("").trim()
            val cli = when (manager) {
                "apatch" -> "/data/adb/apd module install"
                "ksu" -> "/data/adb/ksud module install"
                "magisk" -> "magisk --install-module"
                else -> error("Unsupported root manager")
            }
            // The installer itself checks Zygisk Next and ABI. Never install
            // Zygisk Next, enable another module or reboot automatically.
            execute("set -e; [ -d /data/adb/modules/zygisksu ]; /system/bin/toybox timeout -s TERM -k 5 120 $cli " + quote(archive.absolutePath))
        } finally {
            archive.delete()
        }
    }
}
}n" -lt 300 ] || exit 0
                    sleep 2
                  done
                  am start-foreground-service --user 0 -n ${quote(component)} --ez syj_boot true >/dev/null 2>&1
                ) &
            """.trimIndent() + "\n"
            execute("set -eu; mkdir -p /data/adb/service.d; $guard; umask 077; " +
                "tmp=\$(mktemp /data/adb/service.d/.syj-XXXXXX); trap 'rm -f \"\$tmp\"' EXIT; " +
                "printf '%s' " + quote(script) + " > \"\$tmp\"; chmod 700 \"\$tmp\"; mv -f \"\$tmp\" $BOOT")
        } else {
            execute("set -eu; $guard; rm -f $BOOT")
        }
        Settings.rootBootEnabled = enabled
        Settings.dataStore.flush()
    }

    suspend fun inspectEnhancement(context: Context): String = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val daemon = File(context.applicationInfo.nativeLibraryDir, "libasteriskd.so")
        val output = execute("/system/bin/toybox timeout -s TERM -k 2 5 " + quote(daemon.absolutePath) + " enhancement-info").joinToString("\n")
        if (output == "AE_UNAVAILABLE") return@withContext "AsteriskEnhance unavailable (install / reboot required)"
        check(output.startsWith("AE_INFO 1\n") && output.length <= 512) { "Unexpected DNS module response" }
        output
    }

    suspend fun installEnhancement(context: Context) = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val archive = File.createTempFile("asterisk-enhance-", ".zip", context.cacheDir)
        try {
            context.assets.open("enhance/asterisk-enhance.zip").use { input ->
                archive.outputStream().use { input.copyTo(it) }
            }
            val manager = execute("if [ -x /data/adb/apd ]; then echo apatch; " +
                "elif [ -x /data/adb/ksud ]; then echo ksu; elif command -v magisk >/dev/null 2>&1 && magisk -V >/dev/null 2>&1; then echo magisk; else echo unsupported; fi").joinToString("").trim()
            val cli = when (manager) {
                "apatch" -> "/data/adb/apd module install"
                "ksu" -> "/data/adb/ksud module install"
                "magisk" -> "magisk --install-module"
                else -> error("Unsupported root manager")
            }
            // The installer itself checks Zygisk Next and ABI. Never install
            // Zygisk Next, enable another module or reboot automatically.
            execute("set -e; [ -d /data/adb/modules/zygisksu ]; /system/bin/toybox timeout -s TERM -k 5 120 $cli " + quote(archive.absolutePath))
        } finally {
            archive.delete()
        }
    }
}
}((n+1))
                    [ "${'" -lt 300 ] || exit 0
                    sleep 2
                  done
                  am start-foreground-service --user 0 -n ${quote(component)} --ez syj_boot true >/dev/null 2>&1
                ) &
            """.trimIndent() + "\n"
            execute("set -eu; mkdir -p /data/adb/service.d; $guard; umask 077; " +
                "tmp=\$(mktemp /data/adb/service.d/.syj-XXXXXX); trap 'rm -f \"\$tmp\"' EXIT; " +
                "printf '%s' " + quote(script) + " > \"\$tmp\"; chmod 700 \"\$tmp\"; mv -f \"\$tmp\" $BOOT")
        } else {
            execute("set -eu; $guard; rm -f $BOOT")
        }
        Settings.rootBootEnabled = enabled
        Settings.dataStore.flush()
    }

    suspend fun inspectEnhancement(context: Context): String = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val daemon = File(context.applicationInfo.nativeLibraryDir, "libasteriskd.so")
        val output = execute("/system/bin/toybox timeout -s TERM -k 2 5 " + quote(daemon.absolutePath) + " enhancement-info").joinToString("\n")
        if (output == "AE_UNAVAILABLE") return@withContext "AsteriskEnhance unavailable (install / reboot required)"
        check(output.startsWith("AE_INFO 1\n") && output.length <= 512) { "Unexpected DNS module response" }
        output
    }

    suspend fun installEnhancement(context: Context) = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val archive = File.createTempFile("asterisk-enhance-", ".zip", context.cacheDir)
        try {
            context.assets.open("enhance/asterisk-enhance.zip").use { input ->
                archive.outputStream().use { input.copyTo(it) }
            }
            val manager = execute("if [ -x /data/adb/apd ]; then echo apatch; " +
                "elif [ -x /data/adb/ksud ]; then echo ksu; elif command -v magisk >/dev/null 2>&1 && magisk -V >/dev/null 2>&1; then echo magisk; else echo unsupported; fi").joinToString("").trim()
            val cli = when (manager) {
                "apatch" -> "/data/adb/apd module install"
                "ksu" -> "/data/adb/ksud module install"
                "magisk" -> "magisk --install-module"
                else -> error("Unsupported root manager")
            }
            // The installer itself checks Zygisk Next and ABI. Never install
            // Zygisk Next, enable another module or reboot automatically.
            execute("set -e; [ -d /data/adb/modules/zygisksu ]; /system/bin/toybox timeout -s TERM -k 5 120 $cli " + quote(archive.absolutePath))
        } finally {
            archive.delete()
        }
    }
}
}n" -lt 300 ] || exit 0
                    sleep 2
                  done
                  am start-foreground-service --user 0 -n ${quote(component)} --ez syj_boot true >/dev/null 2>&1
                ) &
            """.trimIndent() + "\n"
            execute("set -eu; mkdir -p /data/adb/service.d; $guard; umask 077; " +
                "tmp=\$(mktemp /data/adb/service.d/.syj-XXXXXX); trap 'rm -f \"\$tmp\"' EXIT; " +
                "printf '%s' " + quote(script) + " > \"\$tmp\"; chmod 700 \"\$tmp\"; mv -f \"\$tmp\" $BOOT")
        } else {
            execute("set -eu; $guard; rm -f $BOOT")
        }
        Settings.rootBootEnabled = enabled
        Settings.dataStore.flush()
    }

    suspend fun inspectEnhancement(context: Context): String = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val daemon = File(context.applicationInfo.nativeLibraryDir, "libasteriskd.so")
        val output = execute("/system/bin/toybox timeout -s TERM -k 2 5 " + quote(daemon.absolutePath) + " enhancement-info").joinToString("\n")
        if (output == "AE_UNAVAILABLE") return@withContext "AsteriskEnhance unavailable (install / reboot required)"
        check(output.startsWith("AE_INFO 1\n") && output.length <= 512) { "Unexpected DNS module response" }
        output
    }

    suspend fun installEnhancement(context: Context) = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val archive = File.createTempFile("asterisk-enhance-", ".zip", context.cacheDir)
        try {
            context.assets.open("enhance/asterisk-enhance.zip").use { input ->
                archive.outputStream().use { input.copyTo(it) }
            }
            val manager = execute("if [ -x /data/adb/apd ]; then echo apatch; " +
                "elif [ -x /data/adb/ksud ]; then echo ksu; elif command -v magisk >/dev/null 2>&1 && magisk -V >/dev/null 2>&1; then echo magisk; else echo unsupported; fi").joinToString("").trim()
            val cli = when (manager) {
                "apatch" -> "/data/adb/apd module install"
                "ksu" -> "/data/adb/ksud module install"
                "magisk" -> "magisk --install-module"
                else -> error("Unsupported root manager")
            }
            // The installer itself checks Zygisk Next and ABI. Never install
            // Zygisk Next, enable another module or reboot automatically.
            execute("set -e; [ -d /data/adb/modules/zygisksu ]; /system/bin/toybox timeout -s TERM -k 5 120 $cli " + quote(archive.absolutePath))
        } finally {
            archive.delete()
        }
    }
}
