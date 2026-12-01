package com.example.pettracker

import android.text.InputType
import android.widget.EditText
import android.widget.ImageButton

/**
 * The eye button inside a password box: tap to show what you typed, tap again to hide it.
 * Used on Login (1 box) and Create account (2 boxes).
 */
object PasswordEye {

    fun attach(box: EditText, eye: ImageButton) {
        var visible = false                       // hidden to start
        show(box, eye, visible)
        eye.setOnClickListener {
            visible = !visible
            show(box, eye, visible)
        }
    }

    private fun show(box: EditText, eye: ImageButton, visible: Boolean) {
        val cursor = box.selectionEnd
        val font = box.typeface                       // changing inputType would switch to a monospace font
        box.inputType = InputType.TYPE_CLASS_TEXT or
            if (visible) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_PASSWORD
        box.typeface = font
        box.setSelection(cursor.coerceIn(0, box.text.length))
        eye.setImageResource(if (visible) R.drawable.ic_eye_off else R.drawable.ic_eye)
        eye.contentDescription = if (visible) "Hide password" else "Show password"
    }
}
