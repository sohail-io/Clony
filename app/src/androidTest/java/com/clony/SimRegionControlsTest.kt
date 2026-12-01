package com.clony

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.test.core.app.ActivityScenario
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test

@SdkSuppress(minSdkVersion = 29)
class SimRegionControlsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    // Inspect the app's own Compose trees, including the GPS dialog window.
    private fun roots(view: View): List<SemanticsNode> = when (view) {
        is RootForTest -> listOf(view.semanticsOwner.rootSemanticsNode)
        is ViewGroup -> (0 until view.childCount).flatMap { roots(view.getChildAt(it)) }
        else -> emptyList()
    }

    private fun nodes(root: SemanticsNode): Sequence<SemanticsNode> = sequence {
        yield(root)
        root.children.forEach { yieldAll(nodes(it)) }
    }

    private fun until(label: String, action: (List<SemanticsNode>) -> Boolean) {
        val end = SystemClock.uptimeMillis() + 5000
        do {
            var done = false
            instrumentation.runOnMainSync {
                val tree = WindowInspector.getGlobalWindowViews().flatMap(::roots).flatMap { nodes(it).toList() }
                done = action(tree)
            }
            if (done) return
            SystemClock.sleep(100)
        } while (SystemClock.uptimeMillis() < end)
        throw AssertionError("Could not find or operate $label")
    }

    private fun SemanticsNode.shows(text: String) =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true ||
            config.getOrNull(SemanticsProperties.EditableText)?.text == text

    private fun click(text: String) = until(text) { tree ->
        tree.firstOrNull { it.shows(text) }?.config?.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true
    }

    private fun expect(text: String) = until(text) { tree -> tree.any { it.shows(text) } }

    @Test fun permissionSettingsAreOfferedForAnOrdinaryApp() {
        ActivityScenario.launch(ComponentActivity::class.java).use { screen ->
            screen.onActivity { activity ->
                activity.setContent { ConnectionOperatorInfoScreen("Example app", null, CloneNetworkIdentitySettings()) {} }
            }
            until("Clony permissions") { tree ->
                if (tree.any { it.shows("Clony permissions") && it.shows("Open settings") &&
                        it.config.getOrNull(SemanticsActions.OnClick) != null }) true
                else {
                    tree.firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.ScrollBy)?.action }?.invoke(0f, 240f)
                    false
                }
            }
        }
    }

    @Test fun coordinatesFollowTheRegionAndAcceptManualEdits() {
        val iso = mutableStateOf("jp")
        ActivityScenario.launch(ComponentActivity::class.java).use { screen ->
            screen.onActivity { activity -> activity.setContent { MockGpsControl(simRegionLocations[iso.value]) } }
            click("Open")
            expect("139.69171")
            until("edit Tokyo latitude") { tree ->
                tree.firstOrNull { it.shows("35.6895") }?.config?.getOrNull(SemanticsActions.SetText)
                    ?.action?.invoke(AnnotatedString("35.7")) == true
            }
            expect("35.7")
            click("Close")
            click("Open")
            expect("35.7")
            click("Close")
            screen.onActivity { iso.value = "sg" }
            click("Open")
            expect("1.28967")
            expect("103.85007")
        }
    }
}
