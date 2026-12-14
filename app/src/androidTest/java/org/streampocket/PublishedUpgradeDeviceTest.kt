package org.streampocket

import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

/** Opt-in test of the installed, signed release, without substituting the download transport. */
class PublishedUpgradeDeviceTest {
    private val instrument get()=InstrumentationRegistry.getInstrumentation()
    private fun nodes(root:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = if(root==null) emptyList() else listOf(root)+(0 until root.childCount).flatMap { nodes(root.getChild(it)) }
    private fun AccessibilityNodeInfo.named(label:String) = text?.toString()==label || contentDescription?.toString()==label
    private fun texts()=nodes(instrument.uiAutomation.rootInActiveWindow).mapNotNull { it.text?.toString() }.distinct().joinToString(" | ")
    private fun waitText(text:String,timeout:Long=15000):AccessibilityNodeInfo {
        val deadline=android.os.SystemClock.elapsedRealtime()+timeout
        while(android.os.SystemClock.elapsedRealtime()<deadline) {
            nodes(instrument.uiAutomation.rootInActiveWindow).firstOrNull { it.named(text) }?.let { return it }
            android.os.SystemClock.sleep(200)
        }
        throw AssertionError("Missing $text; UI: ${texts()}")
    }
    private fun click(text:String) {
        var node:AccessibilityNodeInfo?=waitText(text)
        while(node!=null && !node.isClickable) node=node.parent
        assertTrue("Cannot click $text",node?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true)
    }
    @Test fun installedReleaseUpdatesThroughSystemConfirmation() {
        val args = InstrumentationRegistry.getArguments()
        org.junit.Assume.assumeTrue(args.getString("publishedUpgrade") == "true")
        val previous = requireNotNull(args.getString("fromVersion"))
        val expected = requireNotNull(args.getString("toVersion"))
        val code = requireNotNull(args.getString("toCode")).toLong()
        val pkg = "org.streampocket"
        val context = instrument.targetContext
        fun identity() = context.packageManager.getPackageInfo(pkg, 0)
        val before = identity()
        assertEquals(previous, before.versionName)
        assertTrue(code > androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(before))
        val appLabel = context.packageManager.getApplicationLabel(checkNotNull(before.applicationInfo)).toString()
        val launch = requireNotNull(context.packageManager.getLaunchIntentForPackage(pkg)).apply {
            addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        fun openSettings() {
            // Package replacement may finish by closing the first activity launched after install.
            repeat(3) {
                context.startActivity(launch)
                val deadline = android.os.SystemClock.elapsedRealtime() + 5000
                while(android.os.SystemClock.elapsedRealtime() < deadline) {
                    if(nodes(instrument.uiAutomation.rootInActiveWindow).any { it.named("设置") }) {
                        click("设置");return
                    }
                    android.os.SystemClock.sleep(200)
                }
            }
            fail("Cannot reopen application: ${texts()}")
        }
        openSettings()
        click("应用更新")
        waitText("下载并安装", 60000)
        assertTrue("Unexpected update: ${texts()}", texts().contains("新版 $expected ·"))
        click("下载并安装")
        val deadline = android.os.SystemClock.elapsedRealtime() + 200000
        var confirmed = false
        while (android.os.SystemClock.elapsedRealtime() < deadline && !confirmed) {
            val root = instrument.uiAutomation.rootInActiveWindow
            if (root?.packageName?.contains("packageinstaller") == true) {
                val controls = nodes(root)
                // Android 11 uses INSTALL even when the prompt describes an update.
                // Only accept that generic action for the app we opened above.
                val targetShown = controls.any { it.named(appLabel) }
                val button = controls.firstOrNull {
                    val label = it.text?.toString()
                    it.isClickable && it.isEnabled && (label.equals("Update", ignoreCase = true) || label == "更新" ||
                        targetShown && (label.equals("Install", ignoreCase = true) || label == "安装"))
                }
                confirmed = button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }
            val text = texts()
            if (text.contains("重新下载") || text.contains("检查失败")) fail("Upgrade failed: $text")
            android.os.SystemClock.sleep(200)
        }
        assertTrue("System update confirmation missing: ${texts()}", confirmed)
        val installedDeadline = android.os.SystemClock.elapsedRealtime() + 30000
        while (androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(identity()) != code && android.os.SystemClock.elapsedRealtime() < installedDeadline) {
            android.os.SystemClock.sleep(200)
        }
        val after = identity()
        assertEquals(expected, after.versionName)
        assertEquals(code, androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(after))
        assertEquals(before.firstInstallTime, after.firstInstallTime)
        fun shell(command:String):String = instrument.uiAutomation.executeShellCommand(command).use {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().readText()
        }
        shell("logcat -b crash -c")
        launch.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        openSettings()
        click("应用更新")
        waitText("Pocket Live · $expected")
        assertFalse("Reopening the updated app crashed",shell("logcat -b crash -d").contains("Process: $pkg,"))
    }
}
