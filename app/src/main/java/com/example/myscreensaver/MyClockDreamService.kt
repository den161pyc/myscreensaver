package com.example.myscreensaver

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Geocoder // <-- Для города
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.service.dreams.DreamService
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import androidx.core.app.ActivityCompat
import androidx.preference.PreferenceManager
import com.google.android.gms.location.FusedLocationProviderClient // <-- Google Services
import com.google.android.gms.location.LocationServices
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.concurrent.thread

class MyClockDreamService : DreamService(), SensorEventListener {

    private lateinit var prefs: android.content.SharedPreferences
    private var sensorManager: SensorManager? = null
    private var lightSensor: Sensor? = null
    private var isAutoDimEnabled: Boolean = false

    // Клиент локации
    private lateinit var fusedLocationClient: FusedLocationProviderClient

    // Views
    private var rootView: LinearLayout? = null
    private var clockContainer: FrameLayout? = null
    private var sideContainer: FrameLayout? = null
    private var clockView: TextClock? = null
    private var dateView: TextClock? = null

    // Calendar
    private var calendarContainer: LinearLayout? = null
    private var calendarTitle: TextView? = null
    private var calendarGrid: GridLayout? = null

    // Weather
    private var weatherContainer: LinearLayout? = null
    private var weatherTemp: TextView? = null
    private var weatherDesc: TextView? = null
    // View для города
    private var weatherCity: TextView? = null

    private val handler = Handler(Looper.getMainLooper())
    private val weatherRunnable = object : Runnable {
        override fun run() {
            startWeatherUpdateProcess() // <-- Запускаем процесс обновления
            handler.postDelayed(this, 60 * 60 * 1000)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        hideSystemUI()

        setContentView(R.layout.dream_clock)

        // Инициализация локации
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)

        rootView = findViewById(R.id.dream_root)
        clockContainer = findViewById(R.id.container_clock)
        sideContainer = findViewById(R.id.container_side)
        clockView = findViewById(R.id.clock_view)
        dateView = findViewById(R.id.date_view)

        calendarContainer = findViewById(R.id.custom_calendar_container)
        calendarTitle = findViewById(R.id.calendar_month_title)
        calendarGrid = findViewById(R.id.calendar_grid)

        weatherContainer = findViewById(R.id.weather_container)
        weatherTemp = findViewById(R.id.weather_temp)
        weatherDesc = findViewById(R.id.weather_desc)
        // В XML мы не давали ID последнему TextView, но он там есть.
        // Найдем его как "ребенка" контейнера (индекс 2) или добавим ID в XML.
        // Для простоты, я предполагаю, что вы добавили android:id="@+id/weather_city" в dream_clock.xml
        // Если нет, код будет падать. Лучше найти его так:
        weatherCity = weatherContainer?.getChildAt(2) as? TextView

        prefs = PreferenceManager.getDefaultSharedPreferences(this)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        lightSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_LIGHT)

        applyVisualSettings()

        isAutoDimEnabled = prefs.getBoolean("pref_auto_dim", true)
        if (isAutoDimEnabled && lightSensor != null) {
            sensorManager?.registerListener(this, lightSensor, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    // ... (Методы onWindowFocusChanged, hideSystemUI, onDetachedFromWindow без изменений) ...
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemUI()
    }

    private fun hideSystemUI() {
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        if (isAutoDimEnabled) {
            sensorManager?.unregisterListener(this)
        }
        handler.removeCallbacks(weatherRunnable)
    }

    private fun applyVisualSettings() {
        // ... (Код фона и шрифтов без изменений) ...
        val bgColorCode = prefs.getString("pref_bg_color", "black")
        val colorInt = when (bgColorCode) {
            "blue" -> Color.parseColor("#141E30")
            "gray" -> Color.parseColor("#243B55")
            else -> Color.BLACK
        }
        rootView?.setBackgroundColor(colorInt)

        val fontValue = prefs.getString("pref_font_type", "sans")
        val typeface = getFontFromSettings(fontValue)
        clockView?.typeface = typeface
        dateView?.typeface = typeface
        calendarTitle?.typeface = typeface
        weatherTemp?.typeface = typeface
        weatherDesc?.typeface = typeface
        weatherCity?.typeface = typeface

        val secondWidget = prefs.getString("pref_second_widget", "none")
        val layoutParams = clockContainer?.layoutParams as LinearLayout.LayoutParams

        dateView?.visibility = View.GONE
        calendarContainer?.visibility = View.GONE
        weatherContainer?.visibility = View.GONE
        handler.removeCallbacks(weatherRunnable)

        if (secondWidget == "none") {
            sideContainer?.visibility = View.GONE
            layoutParams.weight = 2f
            clockView?.setTextSize(TypedValue.COMPLEX_UNIT_SP, 140f)
        } else {
            sideContainer?.visibility = View.VISIBLE
            layoutParams.weight = 1f
            clockView?.setTextSize(TypedValue.COMPLEX_UNIT_SP, 90f)

            when (secondWidget) {
                "date" -> dateView?.visibility = View.VISIBLE
                "calendar" -> {
                    calendarContainer?.visibility = View.VISIBLE
                    buildCustomCalendar(typeface)
                }
                "weather" -> {
                    weatherContainer?.visibility = View.VISIBLE
                    weatherRunnable.run() // Старт обновления
                }
            }
        }
        clockContainer?.layoutParams = layoutParams
    }

    // --- НОВАЯ ЛОГИКА ОБНОВЛЕНИЯ ПОГОДЫ ---
    private fun startWeatherUpdateProcess() {
        val isAutoLocation = prefs.getBoolean("pref_weather_auto_location", false)

        // Проверяем, есть ли разрешения
        val hasPermission = ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

        if (isAutoLocation && hasPermission) {
            // Пытаемся получить последнюю известную позицию
            fusedLocationClient.lastLocation.addOnSuccessListener { location ->
                if (location != null) {
                    // Успех: используем координаты GPS
                    fetchYandexWeather(location.latitude.toString(), location.longitude.toString(), true)
                } else {
                    // Неудача (GPS выключен): берем из настроек
                    useManualLocation()
                }
            }.addOnFailureListener {
                useManualLocation()
            }
        } else {
            // Авто-режим выключен или нет прав
            useManualLocation()
        }
    }

    private fun useManualLocation() {
        val lat = prefs.getString("pref_weather_lat", "55.75")
        val lon = prefs.getString("pref_weather_lon", "37.61")
        fetchYandexWeather(lat, lon, false)
    }

    private fun fetchYandexWeather(lat: String?, lon: String?, isAuto: Boolean) {
        val apiKey = prefs.getString("pref_weather_apikey", "") ?: ""
        if (apiKey.isEmpty()) {
            weatherDesc?.text = "Нет API ключа"
            return
        }

        // В отдельном потоке получаем город (Geocoder) и погоду
        thread {
            // 1. Пытаемся определить город (если авто-режим)
            var cityName = "Ручной выбор"
            if (isAuto && lat != null && lon != null) {
                try {
                    val geocoder = Geocoder(this, Locale.getDefault())
                    // Блокирующий вызов, но мы в thread
                    val addresses = geocoder.getFromLocation(lat.toDouble(), lon.toDouble(), 1)
                    if (!addresses.isNullOrEmpty()) {
                        // Берем город (locality) или, если пусто, админ. район
                        cityName = addresses[0].locality ?: addresses[0].subAdminArea ?: "Мое место"
                    }
                } catch (e: Exception) {
                    cityName = "GPS Место"
                }
            } else {
                cityName = "Координаты из настроек"
            }

            // 2. Запрос погоды
            try {
                val urlString = "https://api.weather.yandex.ru/v2/forecast?lat=$lat&lon=$lon&lang=ru_RU"
                val url = URL(urlString)
                val connection = url.openConnection() as HttpURLConnection
                connection.requestMethod = "GET"
                connection.setRequestProperty("X-Yandex-Weather-Key", apiKey)
                connection.connectTimeout = 5000
                connection.readTimeout = 5000

                if (connection.responseCode == 200) {
                    val reader = BufferedReader(InputStreamReader(connection.inputStream))
                    val response = StringBuilder()
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        response.append(line)
                    }
                    reader.close()

                    val json = JSONObject(response.toString())
                    val fact = json.getJSONObject("fact")
                    val temp = fact.getInt("temp")
                    val condition = fact.getString("condition")
                    val conditionText = translateCondition(condition)

                    // Попытка взять город из ответа Яндекса (geo_object), если Geocoder не сработал
                    // val geoTitle = json.optJSONObject("geo_object")?.optJSONObject("locality")?.optString("name")

                    handler.post {
                        weatherTemp?.text = "${if(temp > 0) "+" else ""}$temp°"
                        weatherDesc?.text = conditionText
                        weatherCity?.text = cityName // Обновляем название города
                    }
                } else {
                    handler.post { weatherDesc?.text = "Err ${connection.responseCode}" }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                handler.post { weatherDesc?.text = "Нет связи" }
            }
        }
    }

    private fun translateCondition(code: String): String {
        return when(code) {
            "clear" -> "Ясно"
            "partly-cloudy" -> "Малооблачно"
            "cloudy" -> "Облачно с прояснениями"
            "overcast" -> "Пасмурно"
            "drizzle" -> "Морось"
            "light-rain" -> "Небольшой дождь"
            "rain" -> "Дождь"
            "moderate-rain" -> "Умеренный дождь"
            "heavy-rain" -> "Сильный дождь"
            "continuous-heavy-rain" -> "Длительный дождь"
            "showers" -> "Ливень"
            "wet-snow" -> "Дождь со снегом"
            "light-snow" -> "Небольшой снег"
            "snow" -> "Снег"
            "snow-showers" -> "Снегопад"
            "hail" -> "Град"
            "thunderstorm" -> "Гроза"
            "thunderstorm-with-rain" -> "Дождь с грозой"
            "thunderstorm-with-hail" -> "Гроза с градом"
            else -> code.replace("-", " ").capitalize()
        }
    }

    // ... (Методы buildCustomCalendar, getFontFromSettings, loadCustomFontFromUri, onSensorChanged остаются без изменений) ...
    // Вставьте их сюда из предыдущих ответов
    // Для полноты картины вот календарь:
    private fun buildCustomCalendar(font: Typeface) {
        val grid = calendarGrid ?: return
        grid.removeAllViews()
        val calendar = Calendar.getInstance()
        val currentDay = calendar.get(Calendar.DAY_OF_MONTH)
        val highlightColorString = prefs.getString("pref_calendar_highlight", "#00FFFF")
        val highlightColor = try { Color.parseColor(highlightColorString) } catch (e: Exception) { Color.CYAN }
        val monthFormat = SimpleDateFormat("LLLL yyyy", Locale.getDefault())
        var title = monthFormat.format(calendar.time)
        title = title.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
        calendarTitle?.text = title
        calendarTitle?.setTextColor(highlightColor)
        calendar.set(Calendar.DAY_OF_MONTH, 1)
        val firstDayOfWeek = calendar.get(Calendar.DAY_OF_WEEK)
        val maxDaysInMonth = calendar.getActualMaximum(Calendar.DAY_OF_MONTH)
        val offset = if (firstDayOfWeek == Calendar.SUNDAY) 6 else firstDayOfWeek - 2
        val weekDays = arrayOf("ПН", "ВТ", "СР", "ЧТ", "ПТ", "СБ", "ВС")
        for (dayName in weekDays) {
            val tv = TextView(this)
            tv.text = dayName
            tv.setTextColor(Color.LTGRAY)
            tv.textSize = 14f
            tv.typeface = font
            tv.gravity = Gravity.CENTER
            val params = GridLayout.LayoutParams()
            params.width = 0
            params.height = GridLayout.LayoutParams.WRAP_CONTENT
            params.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
            tv.layoutParams = params
            grid.addView(tv)
        }
        for (i in 0 until offset) {
            val empty = TextView(this)
            val params = GridLayout.LayoutParams()
            params.width = 0
            params.height = GridLayout.LayoutParams.WRAP_CONTENT
            params.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
            empty.layoutParams = params
            grid.addView(empty)
        }
        for (day in 1..maxDaysInMonth) {
            val tv = TextView(this)
            tv.text = day.toString()
            tv.gravity = Gravity.CENTER
            tv.typeface = font
            tv.setPadding(0, 16, 0, 16)
            if (day == currentDay) {
                val circle = GradientDrawable()
                circle.shape = GradientDrawable.OVAL
                circle.setColor(highlightColor)
                tv.background = circle
                tv.setTextColor(Color.BLACK)
                tv.paint.isFakeBoldText = true
                tv.textSize = 24f
            } else {
                tv.background = null
                tv.setTextColor(Color.WHITE)
                tv.textSize = 20f
            }
            val params = GridLayout.LayoutParams()
            params.width = 0
            params.height = GridLayout.LayoutParams.WRAP_CONTENT
            params.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
            tv.layoutParams = params
            grid.addView(tv)
        }
    }

    private fun getFontFromSettings(value: String?): Typeface {
        return try {
            when (value) {
                "serif" -> Typeface.SERIF
                "mono" -> Typeface.MONOSPACE
                "bold" -> Typeface.DEFAULT_BOLD
                "sans" -> Typeface.SANS_SERIF
                "custom_uri" -> loadCustomFontFromUri()
                else -> Typeface.SANS_SERIF
            }
        } catch (e: Exception) { Typeface.SANS_SERIF }
    }

    private fun loadCustomFontFromUri(): Typeface {
        val uriString = prefs.getString("pref_custom_font_uri_string", null) ?: return Typeface.DEFAULT
        val uri = Uri.parse(uriString)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val pfd: ParcelFileDescriptor? = contentResolver.openFileDescriptor(uri, "r")
                if (pfd != null) {
                    Typeface.Builder(pfd.fileDescriptor).build()
                } else {
                    Typeface.DEFAULT
                }
            } else {
                Typeface.DEFAULT
            }
        } catch (e: Exception) { Typeface.DEFAULT }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null || !isAutoDimEnabled) return
        if (event.sensor.type == Sensor.TYPE_LIGHT) {
            val lux = event.values[0]
            val layoutParams = window.attributes
            if (lux < 5) {
                layoutParams.screenBrightness = 0.01f
            } else {
                layoutParams.screenBrightness = -1f
            }
            window.attributes = layoutParams
        }
    }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}