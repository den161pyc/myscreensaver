package com.example.myscreensaver

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat // Импорт Switch

class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(android.R.id.content, SettingsFragment())
                .commit()
        }
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressed()
        return true
    }

    class SettingsFragment : PreferenceFragmentCompat() {

        // Лаунчер для запроса разрешений GPS
        private val requestPermissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { permissions ->
            val granted = permissions.entries.all { it.value }
            if (granted) {
                Toast.makeText(context, "Разрешение получено", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "Без разрешения авто-поиск не работает", Toast.LENGTH_LONG).show()
                // Выключаем галочку обратно, если отказали
                findPreference<SwitchPreferenceCompat>("pref_weather_auto_location")?.isChecked = false
            }
        }

        private val filePickerLauncher = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                result.data?.data?.let { uri ->
                    val fileName = getFileName(uri)
                    if (fileName.endsWith(".ttf", ignoreCase = true) ||
                        fileName.endsWith(".otf", ignoreCase = true)) {
                        saveFontUri(uri)
                    } else {
                        Toast.makeText(context, "Это не шрифт! Выберите файл .ttf", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.preferences, rootKey)

            setupFontPicker()
            setupLocationSwitch() // <-- Настройка свитча локации
        }

        private fun setupLocationSwitch() {
            val autoLocSwitch = findPreference<SwitchPreferenceCompat>("pref_weather_auto_location")

            autoLocSwitch?.setOnPreferenceChangeListener { _, newValue ->
                val isEnabled = newValue as Boolean
                if (isEnabled) {
                    // Если пользователь включает галочку, проверяем права
                    if (!hasLocationPermission()) {
                        // Если прав нет — запрашиваем
                        requestPermissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            )
                        )
                        // Возвращаем true (галочка включится визуально,
                        // но если юзер откажет в диалоге, мы её выключим в колбэке выше)
                        true
                    } else {
                        true
                    }
                } else {
                    true
                }
            }
        }

        private fun hasLocationPermission(): Boolean {
            return ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }

        // ... (Код выбора шрифта оставьте без изменений) ...

        private fun setupFontPicker() {
            val pickFilePref = findPreference<Preference>("pref_pick_font_file")
            val fontTypePref = findPreference<ListPreference>("pref_font_type")
            updateFileSummary(pickFilePref)

            pickFilePref?.setOnPreferenceClickListener {
                openFilePicker()
                true
            }
            fontTypePref?.setOnPreferenceChangeListener { _, newValue ->
                val isCustom = newValue == "custom_uri"
                pickFilePref?.isVisible = isCustom
                if (isCustom) Toast.makeText(context, "Теперь выберите файл ниже", Toast.LENGTH_SHORT).show()
                true
            }
            pickFilePref?.isVisible = fontTypePref?.value == "custom_uri"
        }

        private fun openFilePicker() {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            filePickerLauncher.launch(intent)
        }

        private fun saveFontUri(uri: Uri) {
            val context = requireContext()
            try {
                val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                context.contentResolver.takePersistableUriPermission(uri, takeFlags)
            } catch (e: Exception) { e.printStackTrace() }

            preferenceManager.sharedPreferences?.edit()
                ?.putString("pref_custom_font_uri_string", uri.toString())
                ?.apply()

            val pickFilePref = findPreference<Preference>("pref_pick_font_file")
            updateFileSummary(pickFilePref)
            Toast.makeText(context, "Шрифт загружен!", Toast.LENGTH_SHORT).show()
        }

        private fun updateFileSummary(pref: Preference?) {
            val uriString = preferenceManager.sharedPreferences?.getString("pref_custom_font_uri_string", null)
            if (uriString != null) {
                val uri = Uri.parse(uriString)
                val name = getFileName(uri)
                pref?.summary = "Выбран: $name"
            } else {
                pref?.summary = "Нажмите, чтобы выбрать .ttf файл"
            }
        }

        private fun getFileName(uri: Uri): String {
            var result: String? = null
            if (uri.scheme == "content") {
                try {
                    val cursor = requireContext().contentResolver.query(uri, null, null, null, null)
                    cursor?.use {
                        if (it.moveToFirst()) {
                            val nameIndex = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                            if (nameIndex >= 0) result = it.getString(nameIndex)
                        }
                    }
                } catch (e: Exception) { /* ignore */ }
            }
            if (result == null) {
                result = uri.path
                val cut = result?.lastIndexOf('/')
                if (cut != -1) result = result?.substring(cut!! + 1)
            }
            return result ?: "unknown.ttf"
        }
    }
}