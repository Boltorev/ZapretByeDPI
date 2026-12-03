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
import com.zapret.byedpi.core.SupercellDns
import com.zapret.byedpi.core.VpnPhase
import com.zapret.byedpi.core.VpnRuntime
import com.zapret.byedpi.databinding.ActivitySettingsBinding
import com.zapret.byedpi.service.VpnController
import com.zapret.byedpi.telegram.TelegramPrefs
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
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.zapret.byedpi.core.LocaleManager.wrap(newBase))
    }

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

        setupLanguageSection()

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

        setupNetworkSection()

        binding.bottomNav.setOnItemSelectedListener { item ->
            BottomNavNavigator.navigate(this, R.id.nav_settings, item.itemId)
            true
        }
    }

    override fun onResume() {
        super.onResume()
        com.zapret.byedpi.core.LocaleManager.applyIfNeeded(this)
        binding.bottomNav.selectedItemId = R.id.nav_settings
        binding.swAutostartVpn.isChecked = Autostart.vpnEnabled()
        binding.swAutostartProxy.isChecked = Autostart.proxyEnabled()
        binding.swSupercellDns.isChecked = SupercellDns.enabled()
        binding.swProxyBypass.isChecked = TelegramPrefs.viaBypass()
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

    /**
     * Сеть и DNS: DNS для игр Supercell и маршрут Telegram-прокси.
     *
     * Обе настройки применяются только после перезапуска туннеля, поэтому
     * если обход уже работает — сразу перезапускаем его.
     */
    private fun setupNetworkSection() {
        binding.swSupercellDns.isChecked = SupercellDns.enabled()
        binding.swSupercellDns.setOnCheckedChangeListener { _, checked ->
            if (checked == SupercellDns.enabled()) return@setOnCheckedChangeListener
            SupercellDns.setEnabled(checked)
            AppLog.i(TAG, "DNS для игр Supercell: ${if (checked) "включён" else "выключен"}")
            Toast.makeText(this, R.string.supercell_dns_saved, Toast.LENGTH_LONG).show()
            restartVpnIfRunning()
        }

        binding.swProxyBypass.isChecked = TelegramPrefs.viaBypass()
        binding.swProxyBypass.setOnCheckedChangeListener { _, checked ->
            if (checked == TelegramPrefs.viaBypass()) return@setOnCheckedChangeListener
            TelegramPrefs.setViaBypass(checked)
            AppLog.i(TAG, "Прокси через обход: ${if (checked) "включён" else "выключен"}")
            Toast.makeText(this, R.string.proxy_bypass_saved, Toast.LENGTH_LONG).show()
            restartVpnIfRunning()
        }
    }

    /** Перезапускает обход, если он запущен: новые настройки читаются при старте. */
    private fun restartVpnIfRunning() {
        if (VpnRuntime.state.value.phase == VpnPhase.RUNNING) {
            VpnController.restartAsync(this)
        }
    }
    /** Язык интерфейса: «как в системе», русский, английский, китайский. */
    private fun setupLanguageSection() {
        val current = LocaleManager.current()
        when (current) {
            LocaleManager.RUSSIAN -> binding.rbLangRu.isChecked = true
            LocaleManager.ENGLISH -> binding.rbLangEn.isChecked = true
            LocaleManager.CHINESE -> binding.rbLangZh.isChecked = true
            else -> binding.rbLangSystem.isChecked = true
        }

        binding.btnLanguageSave.setOnClickListener {
            val tag = when {
                binding.rbLangRu.isChecked -> LocaleManager.RUSSIAN
                binding.rbLangEn.isChecked -> LocaleManager.ENGLISH
                binding.rbLangZh.isChecked -> LocaleManager.CHINESE
                else -> LocaleManager.SYSTEM
            }
            val changed = tag != current
            LocaleManager.set(tag)
            Toast.makeText(this, R.string.language_saved, Toast.LENGTH_SHORT).show()
            if (changed) {
                // Пересоздаём экран: attachBaseContext применит новую локаль.
                recreate()
            }
        }
    }
}
