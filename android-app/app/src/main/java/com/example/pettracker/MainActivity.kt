package com.example.pettracker

import android.content.Context
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Patterns
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException

class MainActivity : Activity() {

    // Dark mode: use Light / Dark from Settings > Appearance (or follow the phone)
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        Appearance.apply(this, newBase)
    }

    private lateinit var auth: FirebaseAuth

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        auth = FirebaseAuth.getInstance()

        // Skip login if a user is already logged in
        if (auth.currentUser != null) {
            openHome()
            return
        }

        setContentView(R.layout.activity_main)
        Splash.fadeOut(this)   // Android 12+: the paw splash grows and fades into the login page

        val editEmail = findViewById<EditText>(R.id.editLoginEmail)
        val editPassword = findViewById<EditText>(R.id.editLoginPassword)
        val buttonLogin = findViewById<Button>(R.id.buttonLogin)
        val buttonRegister = findViewById<Button>(R.id.buttonGoRegister)
        val message = findViewById<TextView>(R.id.textLoginMessage)

        // The eye shows / hides the password
        PasswordEye.attach(editPassword, findViewById<ImageButton>(R.id.buttonLoginEye))

        // Typing again hides the last error
        val clearMessage = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { message.visibility = View.GONE }
        }
        editEmail.addTextChangedListener(clearMessage)
        editPassword.addTextChangedListener(clearMessage)

        // Keyboard: "Done" on the password logs in
        editPassword.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) { buttonLogin.performClick(); true } else false
        }

        buttonLogin.setOnClickListener {
            val email = editEmail.text.toString().trim()
            val password = editPassword.text.toString()

            if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                editEmail.error = "Enter a valid email"
                return@setOnClickListener
            }
            if (password.isEmpty()) {
                editPassword.error = "Enter your password"
                return@setOnClickListener
            }

            hideKeyboard(editPassword)
            setLoading(true)
            auth.signInWithEmailAndPassword(email, password)
                .addOnCompleteListener(this) { task ->
                    if (task.isSuccessful) {
                        openHome()
                    } else {
                        setLoading(false)
                        showMessage(errorText(task.exception), isError = true)
                    }
                }
        }

        // Forgot password: Firebase emails a link to choose a new password
        findViewById<TextView>(R.id.textForgotPassword).setOnClickListener {
            val email = editEmail.text.toString().trim()
            if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                editEmail.error = "Enter your email first"
                editEmail.requestFocus()
                return@setOnClickListener
            }
            auth.sendPasswordResetEmail(email).addOnCompleteListener(this) { task ->
                if (task.isSuccessful || task.exception !is FirebaseNetworkException) {
                    showMessage(LoginErrors.resetSent(email), isError = false)
                } else {
                    showMessage(LoginErrors.NO_INTERNET, isError = true)
                }
            }
        }

        buttonRegister.setOnClickListener {
            startActivity(Intent(this, RegisterActivity::class.java))
        }
    }

    /** "Logging in..." on the button, and nothing can be tapped twice while Firebase answers. */
    private fun setLoading(loading: Boolean) {
        val button = findViewById<Button>(R.id.buttonLogin)
        button.isEnabled = !loading
        button.text = if (loading) "Logging in..." else "Log in"
        button.alpha = if (loading) 0.7f else 1f
        findViewById<EditText>(R.id.editLoginEmail).isEnabled = !loading
        findViewById<EditText>(R.id.editLoginPassword).isEnabled = !loading
        findViewById<View>(R.id.textForgotPassword).isEnabled = !loading
        findViewById<Button>(R.id.buttonGoRegister).isEnabled = !loading
    }

    /** Red for problems, green for "reset link sent". */
    private fun showMessage(text: String, isError: Boolean) {
        val message = findViewById<TextView>(R.id.textLoginMessage)
        message.text = text
        message.setTextColor(getColor(if (isError) R.color.heart else R.color.primary))
        message.visibility = View.VISIBLE
    }

    private fun errorText(e: Exception?): String = LoginErrors.message(
        (e as? FirebaseAuthException)?.errorCode, e?.message, e is FirebaseNetworkException)

    private fun hideKeyboard(view: View) {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(view.windowToken, 0)
    }

    override fun onResume() {
        super.onResume()

        if (::auth.isInitialized &&
            auth.currentUser != null &&
            !isFinishing) {
            openHome()
        }
    }

    private fun openHome() {
        // A different account than last time: empty this phone's copies of the other account's
        // data (feeder, calorie content, meals...) and fill them from this account's Firebase data
        auth.currentUser?.uid?.let { AccountData.useAccount(applicationContext, it) }

        // UI-8.3: refresh this phone's meal limit from Firebase (the one the feeder uses),
        // so Home's "meals today" uses it too. Home redraws the count with its next feeding update.
        MealLimitSync.pull(applicationContext) { }

        val intent = Intent(
            this,
            HomeActivity::class.java
        )

        intent.flags =
            Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TASK

        startActivity(intent)
        finish()
    }
}
