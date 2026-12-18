package com.brill.locker

import android.content.pm.PackageManager
import android.util.Log
import rikka.shizuku.Shizuku
import java.util.concurrent.TimeUnit

data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String
) {
    fun isSuccess(): Boolean = exitCode == 0

    override fun toString(): String {
        return "ExitCode: $exitCode\nSTDOUT: $stdout\nSTDERR: $stderr"
    }
}

object ShizukuHelper {

    private const val TAG = "ShizukuHelper"
    private const val COMMAND_TIMEOUT_SECONDS = 10L
    private val INVALID_HOME_PACKAGES = setOf(
        "android",
        "com.android.internal.app",
        "com.android.settings"
    )

    fun isShizukuAvailable(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (e: Exception) {
            false
        }
    }

    fun checkPermission(code: Int): Boolean {
        return try {
            if (!Shizuku.pingBinder()) return false
            if (Shizuku.isPreV11() || Shizuku.getVersion() < 11) return false
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (e: Exception) {
            false
        }
    }

    fun requestPermission(code: Int) {
        try {
            if (!Shizuku.pingBinder()) return
            if (Shizuku.isPreV11() || Shizuku.getVersion() < 11) return
            Shizuku.requestPermission(code)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to request Shizuku permission", e)
        }
    }

    /**
     * Parses the stdout of `cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME`.
     * Pure helper extracted for unit testing.
     */
    fun parseHomeActivityOutput(output: String): Pair<String, String>? {
        for (line in output.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            // Ignore metadata lines (e.g. "priority=0 preferredOrder=0 ... path=/foo/bar isDefault=true")
            if (trimmed.any { it.isWhitespace() }) continue
            if (!trimmed.contains("/")) continue

            val parts = trimmed.split("/")
            if (parts.size != 2) continue

            val pkg = parts[0]
            var cls = parts[1]
            if (pkg.isEmpty() || cls.isEmpty() || cls == ".") continue

            if (cls.startsWith(".")) {
                cls = pkg + cls
            }

            if (pkg !in INVALID_HOME_PACKAGES) {
                return Pair(pkg, cls)
            }
        }
        return null
    }

    fun getHomeActivityFromShell(): Pair<String, String>? {
        val cmd = "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME"
        val result = runShellCommand(cmd)
        return if (result.isSuccess()) {
            parseHomeActivityOutput(result.stdout)
        } else {
            null
        }
    }

    // --- Shell commands ---

    fun setDeviceLauncher(packageName: String, className: String): ShellResult {
        val cmd = "cmd package set-home-activity --user 0 $packageName/$className"
        return runShellCommand(cmd)
    }

    fun clearPreferredActivities(packageName: String): ShellResult {
        val cmd = "pm clear-package-preferred-activities --user 0 $packageName"
        return runShellCommand(cmd)
    }

    fun removeHomeRole(packageName: String): ShellResult {
        val cmd = "cmd role remove-role-holder --user 0 android.app.role.HOME $packageName"
        return runShellCommand(cmd)
    }

    fun setHomeRole(packageName: String): ShellResult {
        val cmd = "cmd role add-role-holder --user 0 android.app.role.HOME $packageName"
        return runShellCommand(cmd)
    }

    fun forceStartHome(packageName: String, className: String): ShellResult {
        val cmd = "am start -a android.intent.action.MAIN -c android.intent.category.HOME -n $packageName/$className"
        return runShellCommand(cmd)
    }

    fun grantNotificationPermission(packageName: String): ShellResult {
        val cmd = "cmd appops set $packageName ACCESS_NOTIFICATION_POLICY allow"
        return runShellCommand(cmd)
    }

    fun allowNotificationListener(componentName: String): ShellResult {
        val cmd = "cmd notification allow_listener $componentName"
        return runShellCommand(cmd)
    }

    // --- Core command execution ---

    private fun newProcessCompat(cmd: Array<String>): java.lang.Process? {
        return try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            method.invoke(null, cmd, null, null) as? java.lang.Process
        } catch (e: Exception) {
            Log.e(TAG, "Reflection failed", e)
            null
        }
    }

    fun runShellCommand(command: String): ShellResult {
        Log.d(TAG, "Exec: $command")
        var process: java.lang.Process? = null
        return try {
            process = newProcessCompat(arrayOf("sh", "-c", command))
                ?: return ShellResult(-1, "", "Failed to spawn process (reflection error)")

            val stdout = StringBuffer()
            val stderr = StringBuffer()

            val stdoutThread = Thread {
                try {
                    process.inputStream.bufferedReader().use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            stdout.append(line).append('\n')
                        }
                    }
                } catch (_: Exception) {
                    // Stream closed on timeout/destroy
                }
            }.apply {
                isDaemon = true
                name = "shizuku-stdout"
                start()
            }

            val stderrThread = Thread {
                try {
                    process.errorStream.bufferedReader().use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            stderr.append(line).append('\n')
                        }
                    }
                } catch (_: Exception) {
                    // Stream closed on timeout/destroy
                }
            }.apply {
                isDaemon = true
                name = "shizuku-stderr"
                start()
            }

            val finished = process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!finished) {
                process.destroy()
                stdoutThread.join(1000)
                stderrThread.join(1000)
                val stderrStr = stderr.toString().trim()
                val timeoutMsg = if (stderrStr.isNotEmpty()) {
                    "Command timed out after ${COMMAND_TIMEOUT_SECONDS}s\n$stderrStr"
                } else {
                    "Command timed out after ${COMMAND_TIMEOUT_SECONDS}s"
                }
                val result = ShellResult(-3, stdout.toString().trim(), timeoutMsg)
                Log.e(TAG, "Command TIMEOUT:\n$result")
                return result
            }

            stdoutThread.join(2000)
            stderrThread.join(2000)

            val exitCode = process.exitValue()
            val result = ShellResult(exitCode, stdout.toString().trim(), stderr.toString().trim())

            if (exitCode != 0) {
                Log.e(TAG, "Command FAILED:\n$result")
            } else {
                Log.i(TAG, "Command SUCCESS:\n$result")
            }

            result
        } catch (e: Exception) {
            Log.e(TAG, "Exception running command", e)
            ShellResult(-2, "", e.message ?: "Unknown error")
        } finally {
            process?.let { p ->
                try {
                    p.outputStream.close()
                } catch (_: Exception) {
                }
                try {
                    p.inputStream.close()
                } catch (_: Exception) {
                }
                try {
                    p.errorStream.close()
                } catch (_: Exception) {
                }
                try {
                    p.destroy()
                } catch (_: Exception) {
                }
            }
        }
    }
}
