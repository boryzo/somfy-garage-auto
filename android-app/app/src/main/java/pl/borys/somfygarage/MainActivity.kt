package pl.borys.somfygarage

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.borys.somfygarage.data.SessionStore
import pl.borys.somfygarage.data.SomfyDevice

class MainActivity : AppCompatActivity() {

    private lateinit var loginSection: LinearLayout
    private lateinit var controlSection: LinearLayout
    private lateinit var emailInput: EditText
    private lateinit var passwordInput: EditText
    private lateinit var loginButton: Button
    private lateinit var deviceInfoText: TextView
    private lateinit var deviceSpinner: Spinner
    private lateinit var openButton: Button
    private lateinit var closeButton: Button
    private lateinit var retryOpenSwitch: SwitchMaterial
    private lateinit var retryDelayRow: LinearLayout
    private lateinit var retryDelayInput: EditText
    private lateinit var refreshDevicesButton: Button
    private lateinit var logoutButton: Button
    private lateinit var statusText: TextView

    private val app by lazy { application as SomfyGarageApp }
    private var loadedDevices: List<SomfyDevice> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        loginSection = findViewById(R.id.loginSection)
        controlSection = findViewById(R.id.controlSection)
        emailInput = findViewById(R.id.emailInput)
        passwordInput = findViewById(R.id.passwordInput)
        loginButton = findViewById(R.id.loginButton)
        deviceInfoText = findViewById(R.id.deviceInfoText)
        deviceSpinner = findViewById(R.id.deviceSpinner)
        openButton = findViewById(R.id.openButton)
        closeButton = findViewById(R.id.closeButton)
        retryOpenSwitch = findViewById(R.id.retryOpenSwitch)
        retryDelayRow = findViewById(R.id.retryDelayRow)
        retryDelayInput = findViewById(R.id.retryDelayInput)
        refreshDevicesButton = findViewById(R.id.refreshDevicesButton)
        logoutButton = findViewById(R.id.logoutButton)
        statusText = findViewById(R.id.statusText)

        loginButton.setOnClickListener { performLogin() }
        openButton.setOnClickListener { app.garageController.open() }
        closeButton.setOnClickListener { app.garageController.close() }
        refreshDevicesButton.setOnClickListener { loadDevices() }
        logoutButton.setOnClickListener {
            app.apiClient.logout()
            loadedDevices = emptyList()
            renderSessionState()
            statusText.text = "Wylogowano."
        }

        val retryEnabled = app.sessionStore.isRetryOpenAfterDelay()
        val retrySeconds = app.sessionStore.getRetryDelaySeconds()
        retryOpenSwitch.isChecked = retryEnabled
        retryDelayInput.setText(retrySeconds.toString())
        retryDelayRow.visibility = if (retryEnabled) View.VISIBLE else View.GONE
        updateOpenButtonLabel(retryEnabled, retrySeconds)

        retryOpenSwitch.setOnCheckedChangeListener { _, isChecked ->
            app.sessionStore.setRetryOpenAfterDelay(isChecked)
            retryDelayRow.visibility = if (isChecked) View.VISIBLE else View.GONE
            app.garageController.refreshIdleState()
            updateOpenButtonLabel(isChecked, app.sessionStore.getRetryDelaySeconds())
        }

        retryDelayInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val parsed = s?.toString()?.toIntOrNull() ?: return
                val clamped = parsed.coerceIn(
                    SessionStore.MIN_RETRY_DELAY_SECONDS,
                    SessionStore.MAX_RETRY_DELAY_SECONDS,
                )
                app.sessionStore.setRetryDelaySeconds(clamped)
                app.garageController.refreshIdleState()
                updateOpenButtonLabel(retryOpenSwitch.isChecked, clamped)
            }
        })

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.garageController.uiState.collect { state ->
                    if (app.apiClient.currentSession() != null) {
                        statusText.text = state.statusBanner
                    }
                }
            }
        }

        renderSessionState()
    }

    private fun updateOpenButtonLabel(retryEnabled: Boolean, delaySeconds: Int) {
        openButton.text = if (retryEnabled) {
            "OTWÓRZ (2×: teraz + za ${delaySeconds}s)"
        } else {
            "OTWÓRZ"
        }
    }

    private fun renderSessionState() {
        val session = app.apiClient.currentSession()
        if (session == null) {
            loginSection.visibility = View.VISIBLE
            controlSection.visibility = View.GONE
            deviceSpinner.visibility = View.GONE
        } else {
            loginSection.visibility = View.GONE
            controlSection.visibility = View.VISIBLE
            val label = session.deviceLabel ?: "Nie wybrano"
            val url = session.deviceUrl ?: "-"
            deviceInfoText.text = "Aktywna brama: $label\n($url)"
        }
    }

    private fun performLogin() {
        val email = emailInput.text.toString().trim()
        val password = passwordInput.text.toString()
        if (email.isBlank() || password.isBlank()) {
            statusText.text = "Wpisz email i hasło."
            return
        }

        loginButton.isEnabled = false
        statusText.text = "Logowanie do Somfy..."

        lifecycleScope.launch {
            try {
                val devices = withContext(Dispatchers.IO) {
                    app.apiClient.login(email, password)
                }
                passwordInput.text.clear()
                bindDeviceList(devices)
                renderSessionState()
                statusText.text = "Zalogowano. Znaleziono urządzeń: ${devices.size}."
            } catch (e: Exception) {
                statusText.text = e.message ?: "Błąd logowania."
            } finally {
                loginButton.isEnabled = true
            }
        }
    }

    private fun loadDevices() {
        refreshDevicesButton.isEnabled = false
        statusText.text = "Odświeżam urządzenia..."

        lifecycleScope.launch {
            try {
                val devices = withContext(Dispatchers.IO) {
                    app.apiClient.refreshDevices()
                }
                bindDeviceList(devices)
                renderSessionState()
                statusText.text = "Odświeżono listę urządzeń (${devices.size})."
            } catch (e: Exception) {
                statusText.text = e.message ?: "Błąd pobierania urządzeń."
            } finally {
                refreshDevicesButton.isEnabled = true
            }
        }
    }

    private fun bindDeviceList(devices: List<SomfyDevice>) {
        loadedDevices = devices
        if (devices.size <= 1) {
            deviceSpinner.visibility = View.GONE
            return
        }

        val labels = devices.map { "${it.label} (${it.uiClass})" }
        deviceSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            labels,
        )
        val currentUrl = app.apiClient.currentSession()?.deviceUrl
        val selectedIdx = devices.indexOfFirst { it.deviceUrl == currentUrl }.coerceAtLeast(0)
        deviceSpinner.setSelection(selectedIdx)
        deviceSpinner.visibility = View.VISIBLE

        deviceSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long,
            ) {
                val chosen = loadedDevices.getOrNull(position) ?: return
                app.sessionStore.updateDevice(chosen.deviceUrl, chosen.label)
                renderSessionState()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }
}
