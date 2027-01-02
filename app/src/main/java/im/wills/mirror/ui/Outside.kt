package im.wills.mirror.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.node.SemanticsModifierNode
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.focused
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import im.wills.mirror.data.Item
import org.json.JSONArray
import org.json.JSONObject

/*
 * What Mirror tells Android is on the screen, for something outside it (Will's voice control, through uiautomator or
 * [onScreen]). Mirror keeps its own focus, so without this Android only sees words. Nothing here draws, takes focus or
 * changes a key.
 *
 *   content-desc   the item's name
 *   focusable      focus can rest on it; focused = it does now (one at most)
 *   selected       the open tab
 *   checked        a switch that's on, the chosen track
 */

/**
 * One thing you can move to, in place of the words inside it. [on]: focus is on it now (null: it only shows, like a tab
 * that changes from elsewhere). Read by Android when it asks, so passing state in recomposes nothing.
 */
fun Modifier.item(name: String, tab: Boolean? = null, checked: Boolean? = null, on: (() -> Boolean)?): Modifier = clearAndSetSemantics {
    contentDescription = name
    if (on != null) focused = on()
    if (tab != null) { role = Role.Tab; selected = tab } else if (on != null) role = Role.Button
    if (checked != null) toggleableState = ToggleableState(checked)
}

/** A picture that stands for words (a logo). */
fun Modifier.says(words: String): Modifier = clearAndSetSemantics { contentDescription = words }

/** Words an [item] beside them already says. */
fun Modifier.unsaid(): Modifier = clearAndSetSemantics { }

/**
 * On a box that slides its pages (outside the slide): Android skips everything inside a box that is itself off the screen,
 * so it goes by where the box stands instead.
 */
fun Modifier.stands(): Modifier = semantics { }

/** Everything inside is out of sight, or behind something, while [hidden]. */
fun Modifier.outOfSight(hidden: () -> Boolean): Modifier = this then OutOfSight(hidden)

private data class OutOfSight(val hidden: () -> Boolean) : ModifierNodeElement<OutOfSightNode>() {
    override fun create() = OutOfSightNode(hidden)
    override fun update(node: OutOfSightNode) { node.hidden = hidden }
    override fun InspectorInfo.inspectableProperties() { name = "outOfSight" }
}
private class OutOfSightNode(var hidden: () -> Boolean) : Modifier.Node(), SemanticsModifierNode {
    override val shouldClearDescendantSemantics get() = hidden()
    override fun SemanticsPropertyReceiver.applySemantics() {}
}

/** "Dune (2021)": tells remakes apart. */
internal fun Item.said() = if (year.isNotEmpty() && !isPerson) "$title ($year)" else title

/**
 * Compose remembers which items are in view and where, and only looks again when something is laid out or renamed. Mirror's
 * pages move as layers, which is neither, so it has to be told: a reader could get the places from the middle of a slide.
 */
private val looks = mutableIntStateOf(0)
internal fun Modifier.readable(): Modifier = semantics { looks.intValue }

/** Tells it, shortly after anything is drawn, while something on the box reads screens (nothing runs otherwise). */
@Composable
internal fun KeepReadable() {
    val view = LocalView.current
    DisposableEffect(view) {
        val readers = view.context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        var waiting = false
        val look = Runnable { waiting = false; looks.intValue++ }
        val drawn = ViewTreeObserver.OnDrawListener { if (!waiting) { waiting = true; view.postDelayed(look, 100) } }
        var on = false
        val change = AccessibilityManager.AccessibilityStateChangeListener { now ->
            if (now != on) { on = now; if (now) { view.viewTreeObserver.addOnDrawListener(drawn); looks.intValue++ } else view.viewTreeObserver.removeOnDrawListener(drawn) }
        }
        readers.addAccessibilityStateChangeListener(change)
        change.onAccessibilityStateChanged(readers.isEnabled)
        onDispose {
            readers.removeAccessibilityStateChangeListener(change)
            change.onAccessibilityStateChanged(false)
            view.removeCallbacks(look)
        }
    }
}

/** Something lies over every page and the side menu. */
internal fun Nav.behind() = menu != null || Greeting.phase.value != GreetPhase.Done || Screensaver.active.value ||
    im.wills.mirror.update.Updater.offer.value != null && !updatePromptHidden(this)

/** [e] is the page being looked at: the others stay alive, unseen or on their way out. */
internal fun Nav.facing(e: Entry): Boolean {
    val t = stack.last()
    val s = side.peek ?: if (stack.size > 1 && (t.leaving || t.phase == Phase.Closing)) stack[stack.size - 2] else t
    return s === e && !behind()
}

/**
 * The same, all at once and without waiting for the picture to stand still as uiautomator does:
 *   adb shell dumpsys activity im.wills.mirror/.MainActivity screen      SCREEN [{"text":"Explore","focus":true,"focused":true,"at":[72,400,300,460]}, ...]
 * "focus": focus can rest on it. The rest as above; what is false is left out, and words that are only words have just "text" and "at".
 */
fun onScreen(root: View): JSONArray {
    looks.intValue++; Snapshot.sendApplyNotifications()
    val out = JSONArray()
    fun read(v: View) {
        if (v is RootForTest) v.accessibilityNodeProvider?.let { p -> read(v.semanticsOwner.unmergedRootSemanticsNode, p, out) }
        else if (v is ViewGroup) for (i in 0 until v.childCount) read(v.getChildAt(i))
    }
    read(root)
    return out
}

private fun read(n: SemanticsNode, p: AccessibilityNodeProvider, out: JSONArray) {
    // Android's own view of it, so both ways always agree
    if (!n.isRoot) p.createAccessibilityNodeInfo(n.id)?.takeIf { it.isVisibleToUser }?.let { i ->
        val words = (i.contentDescription ?: i.text)?.toString().orEmpty()
        val r = android.graphics.Rect().also { i.getBoundsInScreen(it) }
        if (words.isNotBlank() && !r.isEmpty) out.put(JSONObject().put("text", words).apply {
            if (i.isFocusable) put("focus", true)
            if (i.isFocused) put("focused", true)
            if (i.isSelected) put("selected", true)
            @Suppress("DEPRECATION") if (i.isCheckable) put("checked", i.isChecked)
        }.put("at", JSONArray(listOf(r.left, r.top, r.right, r.bottom))))
    }
    n.children.forEach { read(it, p, out) }
}
