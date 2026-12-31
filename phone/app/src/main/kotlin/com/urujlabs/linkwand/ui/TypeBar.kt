package com.urujlabs.linkwand.ui

import android.graphics.*
import android.hardware.*
import android.text.*
import android.view.*
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import com.urujlabs.linkwand.app.*
import com.urujlabs.linkwand.core.*
import com.urujlabs.linkwand.link.*
import kotlin.math.*

/** Typing on the PC with whatever keyboard this phone uses. */
class TypeBar(private val p: ControlPage) {
    private val a = p.a
    private var old = MARK
    private var mine = false
    private val field =
        object : EditText(a) {
                override fun onKeyPreIme(k: Int, e: KeyEvent): Boolean {
                    if (k == KeyEvent.KEYCODE_BACK && e.action == KeyEvent.ACTION_UP) {
                        p.keys(false)
                        return true
                    }
                    return super.onKeyPreIme(k, e)
                }
            }
            .apply {
                setTextColor(look.text)
                setHintTextColor(look.dim)
                textSize = 17f
                background = shape(look.low, a.dp(14).toFloat(), look.a, a.dp(1))
                pad(14, 11)
                maxLines = 3
                minHeight = a.dp(48)
                contentDescription = "Type on the PC"
                imeOptions =
                    EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_NONE
                inputType =
                    InputType.TYPE_CLASS_TEXT or
                        InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                        InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
                setText(MARK)
                setSelection(1)
                addTextChangedListener(
                    object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, x: Int, y: Int, z: Int) {}

                        override fun onTextChanged(s: CharSequence?, x: Int, y: Int, z: Int) {}

                        override fun afterTextChanged(e: Editable) {
                            if (!mine) changed(e)
                        }
                    }
                )
            }
    private val keys =
        Strip(a, "keys", 6).apply {
            for ((n, k) in listOf("Ctrl" to Vk.CTRL, "Alt" to Vk.ALT, "Shift" to Vk.SHIFT, "Win" to Vk.WIN)) {
                lateinit var b: Btn
                b = Btn(a, n) { p.modifier(k, b) }
                p.know(k, b)
                add(b.pad(10, 6))
            }
            for ((n, k) in listOf("Esc" to Vk.ESC, "Tab" to Vk.TAB, "Del" to Vk.DEL)) add(
                Btn(a, n) {
                        p.feel()
                        p.press(k)
                    }
                    .pad(10, 6)
            )
            for ((i, n, k) in
                listOf(
                    Triple("arrow-left", "Left", Vk.LEFT),
                    Triple("arrow-up", "Up", Vk.UP),
                    Triple("arrow-down", "Down", Vk.DOWN),
                    Triple("arrow-right", "Right", Vk.RIGHT),
                )) add(
                a.square(i, n) {
                        p.feel()
                        p.press(k)
                    }
                    .repeats { p.press(k) }
            )
            for (k in
                listOf(
                    "Home",
                    "End",
                    "PageUp",
                    "PageDown",
                    "PrintScreen",
                    "F1",
                    "F2",
                    "F3",
                    "F4",
                    "F5",
                    "F6",
                    "F7",
                    "F8",
                    "F9",
                    "F10",
                    "F11",
                    "F12",
                )) add(
                Btn(a, k.replace("Page", "Page ").replace("PrintS", "Print s")) {
                        p.feel()
                        p.press(Vk.NAMES[k]!!)
                    }
                    .pad(10, 6)
            )
        }
    private val entry = row(a)
    private val enter =
        a.square("corner-down-left", "Enter") {
            p.feel()
            p.press(Vk.ENTER)
            clear()
        }
    private val shut = a.square("chevron-down", "Hide keyboard") { p.keys(false) }
    val view =
        col(a) {
            visibility = View.GONE
            setPadding(a.dp(10), a.dp(6), a.dp(10), a.dp(8))
            background = shape(look.card, 0f)
        }

    init {
        lay()
    }

    /** Keys above the words, or beside them where the screen is wide and low. */
    fun lay() {
        view.removeAllViews()
        entry.removeAllViews()
        if (a.wide) entry.addView(keys, lp(0, WRAP_CONTENT, 1.25f, r = a.dp(8)))
        else view.addView(keys, lp(MATCH_PARENT, b = a.dp(7)))
        entry.addView(field, lp(0, WRAP_CONTENT, 1f))
        entry.addView(enter, lp(WRAP_CONTENT, l = a.dp(8)))
        entry.addView(shut, lp(WRAP_CONTENT, l = a.dp(8)))
        view.addView(entry, lp(MATCH_PARENT))
    }

    /** An invisible letter always comes first, so deleting in an empty field is noticed too. */
    private fun changed(e: Editable) {
        val t = e.toString()
        if (!t.startsWith(MARK)) {
            val rest = t.replace(MARK, "")
            p.send {
                repeat(old.length - 1) { chord(listOf(Vk.BACK)) }
                if (old.length == 1) chord(listOf(Vk.BACK))
                text(rest)
            }
            put(rest)
            return
        }
        val s = Typed.step(old.drop(1), t.drop(1))
        old = t
        // With Ctrl or another key held, a letter is a shortcut, not text.
        if (p.mods && s.text.length == 1 && s.back == 0) {
            val k = Vk.of(s.text[0])
            if (k != null) {
                p.press(k)
                put(t.drop(1).dropLast(1))
                return
            }
        }
        p.send {
            repeat(s.back) { chord(listOf(Vk.BACK)) }
            if (s.text.isNotEmpty()) text(s.text)
        }
        if ('\n' in s.text) clear() else if (t.length > 900 && t.endsWith(" ")) put(t.takeLast(200))
    }

    private fun put(t: String) {
        mine = true
        old = MARK + t
        field.setText(old)
        field.setSelection(old.length)
        mine = false
        a.getSystemService(InputMethodManager::class.java).restartInput(field)
    }

    private fun clear() {
        field.post { put("") }
    }

    fun show(on: Boolean) {
        val m = a.getSystemService(InputMethodManager::class.java)
        if (on) {
            view.visibility = View.VISIBLE
            put("")
            field.requestFocus()
            field.post { m.showSoftInput(field, 0) }
        } else {
            m.hideSoftInputFromWindow(field.windowToken, 0)
            field.clearFocus()
            view.visibility = View.GONE
            p.letGo()
        }
    }

    private companion object {
        const val MARK = "\u200B"
    }
}
