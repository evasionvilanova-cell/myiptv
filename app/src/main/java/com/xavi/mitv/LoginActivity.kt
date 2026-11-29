package com.xavi.mitv

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class LoginActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val editing = intent.getBooleanExtra("edit", false)
        if (!editing && Prefs.creds(this) != null) {
            openMain()
            return
        }
        setContentView(R.layout.activity_login)

        val server = findViewById<EditText>(R.id.server)
        val user = findViewById<EditText>(R.id.user)
        val pass = findViewById<EditText>(R.id.pass)
        val formatBtn = findViewById<Button>(R.id.format)
        val langBtn = findViewById<Button>(R.id.lang)
        fun refreshLang() {
            val l = Prefs.catalogLang(this)
            langBtn.text = getString(R.string.lang_label, getString(
                when (l) {
                    "ES" -> R.string.lang_es
                    "EN" -> R.string.lang_en
                    "FR" -> R.string.lang_fr
                    else -> R.string.lang_all
                }
            ))
        }
        refreshLang()
        langBtn.setOnClickListener {
            val opts = LangFilter.OPTIONS
            val next = opts[(opts.indexOf(Prefs.catalogLang(this)) + 1).mod(opts.size)]
            Prefs.setCatalogLang(this, next)
            Store.lang = next
            Store.reset()   // se recargará el catálogo con el nuevo idioma
            refreshLang()
        }
        val loginBtn = findViewById<Button>(R.id.login)
        val status = findViewById<TextView>(R.id.status)

        Prefs.creds(this)?.let {
            server.setText(it.server)
            user.setText(it.user)
            pass.setText(it.pass)
        }

        fun refreshFormat() {
            formatBtn.text = getString(R.string.format_label, Prefs.format(this).uppercase())
        }
        refreshFormat()
        formatBtn.setOnClickListener {
            Prefs.setFormat(this, if (Prefs.format(this) == "ts") "m3u8" else "ts")
            refreshFormat()
        }

        loginBtn.setOnClickListener {
            val c = Creds(
                Xtream.normalizeServer(server.text.toString()),
                user.text.toString().trim(),
                pass.text.toString().trim(),
            )
            if (c.user.isEmpty() || c.pass.isEmpty()) {
                status.text = getString(R.string.missing_fields)
                return@setOnClickListener
            }
            loginBtn.isEnabled = false
            status.text = getString(R.string.connecting)
            lifecycleScope.launch {
                val ok = try {
                    Xtream.login(c)
                } catch (e: Exception) {
                    status.text = getString(R.string.connection_error, e.message ?: "?")
                    loginBtn.isEnabled = true
                    return@launch
                }
                if (ok) {
                    Prefs.saveCreds(this@LoginActivity, c)
                    Store.reset()
                    openMain()
                } else {
                    status.text = getString(R.string.wrong_login)
                    loginBtn.isEnabled = true
                }
            }
        }
    }

    private fun openMain() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        finish()
    }
}
