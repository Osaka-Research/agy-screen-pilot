package com.agy.screenpilot

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val bridgeClient = BridgeClient()

    private lateinit var overlayStatusView: TextView
    private lateinit var accStatusView: TextView
    private lateinit var micStatusView: TextView
    private lateinit var bridgeStatusView: TextView
    private lateinit var bridgeUrlInput: EditText
    private lateinit var toggleOverlayBtn: Button

    private val audioPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshStatus() }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun cardBg(color: Int = Color.parseColor("#111A2E"), stroke: Int = Color.parseColor("#1E293B")): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), stroke)
        }

    private fun btnBg(color: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(10).toFloat()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0B1220"))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(28))
        }

        val heading = TextView(this).apply {
            text = "Agy Screen Pilot"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
        }
        val subtitle = TextView(this).apply {
            text = "Floating Android overlay powered by your local Termux agy bridge."
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(4), 0, dp(16))
        }
        root.addView(heading)
        root.addView(subtitle)

        // Card 1: Bridge Settings
        val bridgeCard = makeCard("1. Termux agy Bridge")
        bridgeUrlInput = EditText(this).apply {
            setText(Prefs.bridgeUrl(this@MainActivity))
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            hint = Prefs.DEFAULT_URL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = cardBg(Color.parseColor("#0F172A"), Color.parseColor("#334155"))
        }
        val modelLabel = TextView(this).apply {
            text = "Gemini Model:"
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(10), 0, dp(4))
        }
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, Prefs.MODELS)
            val savedIdx = Prefs.MODELS.indexOf(Prefs.model(this@MainActivity)).coerceAtLeast(0)
            setSelection(savedIdx)
            background = cardBg(Color.parseColor("#1E293B"), Color.parseColor("#334155"))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    (view as? TextView)?.setTextColor(Color.WHITE)
                    Prefs.setModel(this@MainActivity, Prefs.MODELS[position])
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        bridgeStatusView = TextView(this).apply {
            text = "Not checked yet"
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(8), 0, dp(8))
        }
        val testBtn = makeButton("Save & Test Bridge", Color.parseColor("#38BDF8"), Color.parseColor("#0F172A")) {
            Prefs.setBridgeUrl(this, bridgeUrlInput.text.toString())
            testBridge()
        }
        bridgeCard.addView(bridgeUrlInput)
        bridgeCard.addView(modelLabel)
        bridgeCard.addView(spinner)
        bridgeCard.addView(bridgeStatusView)
        bridgeCard.addView(testBtn)
        root.addView(bridgeCard)

        // Card 2: Overlay Permission
        val overlayCard = makeCard("2. Floating Overlay Permission")
        overlayStatusView = TextView(this).apply {
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, 0, 0, dp(8))
        }
        val overlayBtn = makeButton("Grant Display Over Other Apps", Color.parseColor("#1E293B"), Color.WHITE) {
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            startActivity(intent)
        }
        overlayCard.addView(overlayStatusView)
        overlayCard.addView(overlayBtn)
        root.addView(overlayCard)

        // Card 3: Accessibility Service
        val accCard = makeCard("3. Accessibility Agent Service")
        accStatusView = TextView(this).apply {
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, 0, 0, dp(8))
        }
        val note = TextView(this).apply {
            text = "Android 13+ tip: If Android greyed out Accessibility, open App Info -> 3-dots menu -> Allow restricted settings, then return here."
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, 0, 0, dp(10))
        }
        val accBtn = makeButton("Open Accessibility Settings", Color.parseColor("#1E293B"), Color.WHITE) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        val appInfoBtn = makeButton("Open App Info (Restricted Settings)", Color.parseColor("#1E293B"), Color.parseColor("#CBD5E1")) {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            startActivity(intent)
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(8)
        }
        accCard.addView(accStatusView)
        accCard.addView(note)
        accCard.addView(accBtn)
        accCard.addView(appInfoBtn)
        root.addView(accCard)

        // Card 4: Microphone Permission (for voice commands)
        val micCard = makeCard("4. Voice Input (Microphone)")
        micStatusView = TextView(this).apply {
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, 0, 0, dp(8))
        }
        val micBtn = makeButton("Grant Microphone Permission", Color.parseColor("#1E293B"), Color.WHITE) {
            audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
        micCard.addView(micStatusView)
        micCard.addView(micBtn)
        root.addView(micCard)

        // Launch Overlay Button
        toggleOverlayBtn = makeButton("Launch Floating Overlay", Color.parseColor("#22C55E"), Color.parseColor("#0F172A")) {
            Prefs.setBridgeUrl(this, bridgeUrlInput.text.toString())
            val svc = ScreenPilotAccessibilityService.instance
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Grant overlay permission first.", Toast.LENGTH_SHORT).show()
                return@makeButton
            }
            if (svc == null) {
                Toast.makeText(this, "Enable Agy Screen Pilot in Accessibility Settings first.", Toast.LENGTH_LONG).show()
                return@makeButton
            }
            if (svc.isOverlayShowing()) {
                svc.hideOverlay()
            } else {
                svc.showOverlay()
                moveTaskToBack(true)
            }
            refreshStatus()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(8)
        }
        root.addView(toggleOverlayBtn)

        scroll.addView(root)
        setContentView(scroll)
        handleRemoteIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleRemoteIntent(intent)
    }

    private fun handleRemoteIntent(incoming: Intent?) {
        if (incoming == null) return
        val stop = incoming.getBooleanExtra("stop", false)
        val task = incoming.getStringExtra(RemoteControlReceiver.EXTRA_TASK)?.trim().orEmpty()
        if (!stop && task.isEmpty()) return

        incoming.getStringExtra(RemoteControlReceiver.EXTRA_BRIDGE_URL)?.trim()?.takeIf { it.isNotEmpty() }?.let {
            Prefs.setBridgeUrl(this, it)
        }
        incoming.getStringExtra(RemoteControlReceiver.EXTRA_MODEL)?.trim()?.takeIf { it.isNotEmpty() }?.let {
            Prefs.setModel(this, it)
        }

        val svc = ScreenPilotAccessibilityService.instance
        if (svc == null) {
            Toast.makeText(this, "Enable Agy Screen Pilot Accessibility Service first.", Toast.LENGTH_LONG).show()
            return
        }
        if (stop) {
            svc.stopTask("Stopped via Termux intent.")
            moveTaskToBack(true)
            return
        }
        if (Settings.canDrawOverlays(this) && !svc.isOverlayShowing()) {
            svc.showOverlay()
        }
        svc.startTask(task)
        moveTaskToBack(true)
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        testBridge()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun makeCard(title: String): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = cardBg()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        val header = TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(0, 0, 0, dp(8))
        }
        card.addView(header)
        return card
    }

    private fun makeButton(label: String, bgColor: Int, textColor: Int, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(textColor)
            background = btnBg(bgColor)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(44)
            )
            setOnClickListener { onClick() }
        }
    }

    private fun refreshStatus() {
        val canOverlay = Settings.canDrawOverlays(this)
        overlayStatusView.text = if (canOverlay) "Status: Granted" else "Status: Not granted"
        overlayStatusView.setTextColor(Color.parseColor(if (canOverlay) "#22C55E" else "#F59E0B"))

        val svc = ScreenPilotAccessibilityService.instance
        accStatusView.text = if (svc != null) "Status: Active & connected" else "Status: Not enabled"
        accStatusView.setTextColor(Color.parseColor(if (svc != null) "#22C55E" else "#F59E0B"))

        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        micStatusView.text = if (hasMic) "Status: Granted (voice ready)" else "Status: Optional — grant for voice commands"
        micStatusView.setTextColor(Color.parseColor(if (hasMic) "#22C55E" else "#F59E0B"))

        toggleOverlayBtn.text = if (svc?.isOverlayShowing() == true) "Hide Floating Overlay" else "Launch Floating Overlay"
    }

    private fun testBridge() {
        val url = Prefs.bridgeUrl(this)
        bridgeStatusView.text = "Testing $url…"
        bridgeStatusView.setTextColor(Color.parseColor("#94A3B8"))
        scope.launch {
            val res = withContext(Dispatchers.IO) { bridgeClient.checkHealth(url) }
            bridgeStatusView.text = if (res.ok) "Bridge OK: ${res.detail}" else "Bridge unreachable: ${res.detail}"
            bridgeStatusView.setTextColor(Color.parseColor(if (res.ok) "#22C55E" else "#EF4444"))
        }
    }
}
