package io.github.ivosetyadi.wandreply

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import io.github.ivosetyadi.wandreply.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var views: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        views = ActivityMainBinding.inflate(layoutInflater)
        setContentView(views.root)

        LogStore.attach(this)
        views.rulesInput.setText(RuleStore.readRaw(this))

        views.accessButton.setOnClickListener {
            startActivity(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        views.enabledSwitch.setOnCheckedChangeListener { _, checked ->
            Settings.setEnabled(this, checked)
        }
        views.captureSwitch.setOnCheckedChangeListener { _, checked ->
            LogStore.setCapturing(this, checked)
            showLog()
        }
        views.saveButton.setOnClickListener { save() }
        views.exampleButton.setOnClickListener {
            views.rulesInput.setText(
                RuleSet.json.encodeToString(RuleSet.serializer(), RuleSet.example())
            )
            showProblems(emptyList())
        }
        views.refreshButton.setOnClickListener { showLog() }
        views.clearButton.setOnClickListener { LogStore.clear(); showLog() }
    }

    override fun onResume() {
        super.onResume()
        val granted = hasNotificationAccess()
        views.accessState.text = getString(if (granted) R.string.access_on else R.string.access_off)
        views.accessButton.isEnabled = !granted
        views.enabledSwitch.isChecked = Settings.isEnabled(this)
        views.captureSwitch.isChecked = Settings.isCapturing(this)
        showLog()
    }

    private fun save() {
        val raw = views.rulesInput.text.toString()
        val parsed = RuleSet.parse(raw)
        val ruleSet = parsed.getOrElse {
            showProblems(listOf("JSON could not be read: ${it.message}"))
            return
        }
        val problems = ruleSet.validate()
        if (problems.isNotEmpty()) {
            // Faulty rules are deliberately NOT saved. A rule with no conditions
            // would reply to everything; better to fail here than in someone's group.
            showProblems(problems)
            return
        }
        RuleStore.writeRaw(this, raw)
        showProblems(emptyList())
        Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()
    }

    private fun showProblems(problems: List<String>) {
        views.rulesProblems.text = problems.joinToString("\n") { "• $it" }
    }

    private fun showLog() {
        val lines = LogStore.snapshot()
        views.logView.text =
            if (lines.isEmpty()) getString(R.string.log_empty) else lines.joinToString("\n")
    }

    private fun hasNotificationAccess(): Boolean {
        val flat = AndroidSettings.Secure.getString(
            contentResolver, "enabled_notification_listeners"
        ) ?: return false
        val me = ComponentName(this, ReplyService::class.java)
        return flat.split(":").any { ComponentName.unflattenFromString(it) == me }
    }
}
