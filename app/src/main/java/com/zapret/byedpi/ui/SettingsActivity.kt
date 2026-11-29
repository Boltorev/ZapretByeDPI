package com.zapret.byedpi.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.zapret.byedpi.R
import com.zapret.byedpi.core.AppLog
import com.zapret.byedpi.core.Autostart
import com.zapret.byedpi.core.LocaleManager
import com.zapret.byedpi.core.SettingsBackup
import com.zapret.byedpi.databinding.ActivitySettingsBinding
import com.zapret.byedpi.service.VpnController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Настройки: приложения и домены, автозапуск, резервная копия.
 *
 * Автозапуск по умолчанию выключен: пользователь сам отмечает, что поднимать
 * после перезагрузки — VPN, Telegram-прокси или и то и другое.
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        val saved = SettingsBackup.export(this, uri)
        Toast.makeText(
            this,
            if (saved) R.string.backup_export_ok else R.string.backup_export_fail,
            Toast.LENGTH_LONG
        ).show()
        if (saved) AppLog.i(TAG, "Настройки сохранены: $uri")
    }

    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        confirmImport(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        binding.bottomNav.selectedItemId = R.id.nav_settings
        setContentView(binding.root)

        binding.btnApps.setOnClickListener {
            startActivity(Intent(this, AppListActivity::class.java))
        }
        binding.btnDomains.setOnClickListener {
            startActivity(Intent(this, DomainListActivity::class.java))
        }

        setupLanguageSpinner()

        // Автозапуск: сохраняем сразу, отдельной кнопки не нужно.
        binding.swAutostartVpn.isChecked = Autostart.vpnEnabled()
        binding.swAutostartProxy.isChecked = Autostart.proxyEnabled()
        binding.swAutostartVpn.setOnCheckedChangeListener { _, checked ->
            Autostart.setVpn(checked)
            AppLog.i(TAG, "Автозапуск VPN: ${if (checked) "включён" else "выключен"}")
        }
        binding.swAutostartProxy.setOnCheckedChangeListener { _, checked ->
            Autostart.setProxy(checked)
            AppLog.i(TAG, "Автозапуск прокси: ${if (checked) "включён" else "выключен"}")
        }

        binding.btnBackupExport.setOnClickListener {
            exportLauncher.launch(SettingsBackup.suggestFileName())
        }
        binding.btnBackupImport.setOnClickListener {
            importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
        }

        binding.bottomNav.setOnItemSelectedListener { item ->
            BottomNavNavigator.navigate(this, R.id.nav_settings, item.itemId)
            true
        }
    }

    override fun onResume() {
        super.onResume()
        binding.bottomNav.selectedItemId = R.id.nav_settings
        binding.swAutostartVpn.isChecked = Autostart.vpnEnabled()
        binding.swAutostartProxy.isChecked = Autostart.proxyEnabled()
    }

    private fun confirmImport(uri: Uri) {
        AlertDialog.Builder(this)
            .setTitle(R.string.backup_import)
            .setMessage(R.string.backup_import_confirm)
            .setPositiveButton(android.R.string.ok) { _, _ -> doImport(uri) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun doImport(uri: Uri) {
        lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) { SettingsBackup.import(this@SettingsActivity, uri) }
            if (count < 0) {
                Toast.makeText(this@SettingsActivity, R.string.backup_import_fail, Toast.LENGTH_LONG).show()
                return@launch
            }
            binding.swAutostartVpn.isChecked = Autostart.vpnEnabled()
            binding.swAutostartProxy.isChecked = Autostart.proxyEnabled()
            Toast.makeText(this@SettingsActivity, R.string.backup_import_ok, Toast.LENGTH_LONG).show()
            AppLog.i(TAG, "Настройки восстановлены из копии ($count ключей)")

            // Новые правила приложений и домены применяются только после
            // перезапуска туннеля.
            if (com.zapret.byedpi.core.VpnRuntime.state.value.phase ==
                com.zapret.byedpi.core.VpnPhase.RUNNING
            ) {
                VpnController.restartAsync(this@SettingsActivity)
            }
        }
    }

    companion object {
        private const val TAG = "Settings"
    }
    /** Выбор языка: «как в системе», русский, английский, китайский. */
    private fun setupLanguageSpinner() {
        val tags = LocaleManager.supported
        val labels = tags.map { tag ->
            when (tag) {
                LocaleManager.SYSTEM -> getString(R.string.language_system)
                LocaleManager.RUSSIAN -> getString(R.string.language_ru)
                LocaleManager.ENGLISH -> getString(R.string.language_en)
                LocaleManager.CHINESE -> getString(R.string.language_zh)
                else -> tag
            }
        }
        val adapter = android.widget.ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            labels
        )
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spLanguage.adapter = adapter

        val currentIndex = tags.indexOf(LocaleManager.current()).coerceAtLeast(0)
        binding.spLanguage.setSelection(currentIndex, false)

        binding.spLanguage.onItemSelectedListener =
            object : android.widget.AdapterView.OnItemSelectedListener {
                private var first = true

                override fun onItemSelected(
                    parent: android.widget.AdapterView<*>?,
                    view: android.view.View?,
                    position: Int,
                    id: Long
                ) {
                    // Первый вызов приходит сразу после setSelection — пропускаем,
                    // иначе приложение пересоздастся при каждом открытии настроек.
                    if (first) { first = false; return }
                    if (position == currentIndex) return
                    LocaleManager.set(this@SettingsActivity, tags[position])
                    recreate()
                }

                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            }
    }
}
