package nodomain.freeyourgadget.gadgetbridge.activities.debug

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractPreferenceFragment
import nodomain.freeyourgadget.gadgetbridge.model.WeatherSpec
import nodomain.freeyourgadget.gadgetbridge.model.WeatherSpec.Daily
import nodomain.freeyourgadget.gadgetbridge.model.weather.Weather
import nodomain.freeyourgadget.gadgetbridge.model.weather.WeatherMapper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class WeatherDebugFragment : AbstractPreferenceFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.debug_preferences_weather, rootKey)

        findPreference<Preference>("pref_debug_send_weather")?.setOnPreferenceClickListener {
            if (Weather.getWeatherSpecs().isEmpty()) {
                val weatherSpec = WeatherSpec()
                weatherSpec.forecasts = ArrayList()

                weatherSpec.location = "Green Hill"
                weatherSpec.currentConditionCode = 601 // snow
                weatherSpec.currentCondition =
                    WeatherMapper.getConditionString(requireContext(), weatherSpec.currentConditionCode)

                weatherSpec.currentTemp = 15 + 273
                weatherSpec.currentHumidity = 30

                weatherSpec.windSpeed = 10f
                weatherSpec.windDirection = 12
                weatherSpec.timestamp = (System.currentTimeMillis() / 1000).toInt()
                weatherSpec.todayMinTemp = 10 + 273
                weatherSpec.todayMaxTemp = 25 + 273

                for (i in 0..4) {
                    val gbForecast = Daily()
                    gbForecast.minTemp = 10 + i + 273
                    gbForecast.maxTemp = 25 + i + 273

                    gbForecast.conditionCode = 800 // clear
                    weatherSpec.forecasts.add(gbForecast)
                }
                Weather.setWeatherSpec(mutableListOf(weatherSpec))
                reloadCachedWeather()
            }

            // TODO only selected device
            GBApplication.deviceService().onSendWeather()

            true
        }

        reloadCachedWeather()
    }

    private fun reloadCachedWeather() {
        val cachedWeatherHeader: PreferenceCategory = findPreference("pref_header_cached_weather")!!

        val weatherSpecs: List<WeatherSpec> = Weather.getWeatherSpecs()

        var i = 0
        while (i < cachedWeatherHeader.preferenceCount) {
            val preference: Preference = cachedWeatherHeader.getPreference(i)
            if (preference.key.startsWith(PREF_CACHED_WEATHER)) {
                cachedWeatherHeader.removePreference(preference)
                i--
            }
            i++
        }

        if (weatherSpecs.isEmpty()) {
            val prefNoWeather = Preference(requireContext())
            prefNoWeather.setKey(PREF_CACHED_WEATHER + "none")
            prefNoWeather.setIcon(R.drawable.ic_wb_sunny)
            prefNoWeather.title = "No cached weather"

            cachedWeatherHeader.addPreference(prefNoWeather)
        } else {
            for ((i, weatherSpec) in weatherSpecs.withIndex()) {
                val prefWeather = Preference(requireContext())
                prefWeather.setOnPreferenceClickListener { preference: Preference? ->
                    displayWeatherInfo(weatherSpec)
                    true
                }

                prefWeather.setKey(PREF_CACHED_WEATHER + i)
                prefWeather.setIcon(R.drawable.ic_wb_sunny)
                prefWeather.title = weatherSpec.location

                cachedWeatherHeader.addPreference(prefWeather)
            }
        }
    }

    private fun displayWeatherInfo(weatherSpec: WeatherSpec) {
        val weatherInfo = getWeatherInfo(weatherSpec)

        MaterialAlertDialogBuilder(requireContext())
            .setCancelable(true)
            .setTitle("Cached Weather Data")
            .setMessage(weatherInfo)
            .setPositiveButton(R.string.ok, { dialog, which -> })
            .setNeutralButton(android.R.string.copy) { dialog: DialogInterface?, which: Int ->
                val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("Weather Info", weatherInfo)
                clipboard.setPrimaryClip(clip)
            }
            .show()
    }

    private fun getWeatherInfo(weatherSpec: WeatherSpec): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.ROOT)

        val builder = StringBuilder()

        builder.append("Location: ").append(weatherSpec.location).append("\n")
        builder.append("Timestamp: ").append(weatherSpec.timestamp).append("\n")
        builder.append("Current Temp: ").append(weatherSpec.currentTemp).append(" K\n")
        builder.append("Max Temp: ").append(weatherSpec.todayMaxTemp).append(" K\n")
        builder.append("Min Temp: ").append(weatherSpec.todayMinTemp).append(" K\n")
        builder.append("Condition: ").append(weatherSpec.currentCondition).append("\n")
        builder.append("Condition Code: ").append(weatherSpec.currentConditionCode).append("\n")
        builder.append("Humidity: ").append(weatherSpec.currentHumidity).append("\n")
        builder.append("Wind Speed: ").append(weatherSpec.windSpeed).append(" kmph\n")
        builder.append("Wind Direction: ").append(weatherSpec.windDirection).append(" deg\n")
        builder.append("UV Index: ").append(weatherSpec.uvIndex).append("\n")
        builder.append("Precip Probability: ").append(weatherSpec.precipProbability).append(" %\n")
        builder.append("Dew Point: ").append(weatherSpec.dewPoint).append(" K\n")
        builder.append("Pressure: ").append(weatherSpec.pressure).append(" mb\n")
        builder.append("Cloud Cover: ").append(weatherSpec.cloudCover).append(" %\n")
        builder.append("Visibility: ").append(weatherSpec.visibility).append(" m\n")
        builder.append("Sun Rise: ").append(sdf.format(Date(weatherSpec.sunRise * 1000L))).append("\n")
        builder.append("Sun Set: ").append(sdf.format(Date(weatherSpec.sunSet * 1000L))).append("\n")
        builder.append("Moon Rise: ").append(sdf.format(Date(weatherSpec.moonRise * 1000L))).append("\n")
        builder.append("Moon Set: ").append(sdf.format(Date(weatherSpec.moonSet * 1000L))).append("\n")
        builder.append("Moon Phase: ").append(weatherSpec.moonPhase).append(" deg\n")
        builder.append("Latitude: ").append(weatherSpec.latitude).append("\n")
        builder.append("Longitude: ").append(weatherSpec.longitude).append("\n")
        builder.append("Feels Like Temp: ").append(weatherSpec.feelsLikeTemp).append(" K\n")
        builder.append("Is Current Location: ").append(weatherSpec.getIsCurrentLocation()).append("\n")

        if (weatherSpec.airQuality != null) {
            builder.append("Air Quality aqi: ").append(weatherSpec.airQuality!!.aqi).append("\n")
            builder.append("Air Quality co: ").append(weatherSpec.airQuality!!.co).append("\n")
            builder.append("Air Quality no2: ").append(weatherSpec.airQuality!!.no2).append("\n")
            builder.append("Air Quality o3: ").append(weatherSpec.airQuality!!.o3).append("\n")
            builder.append("Air Quality pm10: ").append(weatherSpec.airQuality!!.pm10).append("\n")
            builder.append("Air Quality pm25: ").append(weatherSpec.airQuality!!.pm25).append("\n")
            builder.append("Air Quality so2: ").append(weatherSpec.airQuality!!.so2).append("\n")
            builder.append("Air Quality coAqi: ").append(weatherSpec.airQuality!!.coAqi).append("\n")
            builder.append("Air Quality no2Aqi: ").append(weatherSpec.airQuality!!.no2Aqi).append("\n")
            builder.append("Air Quality o3Aqi: ").append(weatherSpec.airQuality!!.o3Aqi).append("\n")
            builder.append("Air Quality pm10Aqi: ").append(weatherSpec.airQuality!!.pm10Aqi).append("\n")
            builder.append("Air Quality pm25Aqi: ").append(weatherSpec.airQuality!!.pm25Aqi).append("\n")
            builder.append("Air Quality so2Aqi: ").append(weatherSpec.airQuality!!.so2Aqi).append("\n")
        } else {
            builder.append("Air Quality: null\n")
        }

        var i = 0
        for (daily in weatherSpec.forecasts) {
            builder.append("-------------\n")
            builder.append("-->Day ").append(i++).append("\n")
            builder.append("Max Temp: ").append(daily.maxTemp).append(" K\n")
            builder.append("Min Temp: ").append(daily.minTemp).append(" K\n")
            builder.append("Condition Code: ").append(daily.conditionCode).append("\n")
            builder.append("Humidity: ").append(daily.humidity).append("\n")
            builder.append("Wind Speed: ").append(daily.windSpeed).append(" kmph\n")
            builder.append("Wind Direction: ").append(daily.windDirection).append(" deg\n")
            builder.append("UV Index: ").append(daily.uvIndex).append("\n")
            builder.append("Precip Probability: ").append(daily.precipProbability).append(" %\n")
            builder.append("Sun Rise: ").append(sdf.format(Date(daily.sunRise * 1000L))).append("\n")
            builder.append("Sun Set: ").append(sdf.format(Date(daily.sunSet * 1000L))).append("\n")
            builder.append("Moon Rise: ").append(sdf.format(Date(daily.moonRise * 1000L))).append("\n")
            builder.append("Moon Set: ").append(sdf.format(Date(daily.moonSet * 1000L))).append("\n")
            builder.append("Moon Phase: ").append(daily.moonPhase).append(" deg\n")

            if (daily.airQuality != null) {
                builder.append("Air Quality aqi: ").append(daily.airQuality!!.aqi).append("\n")
                builder.append("Air Quality co: ").append(daily.airQuality!!.co).append("\n")
                builder.append("Air Quality no2: ").append(daily.airQuality!!.no2).append("\n")
                builder.append("Air Quality o3: ").append(daily.airQuality!!.o3).append("\n")
                builder.append("Air Quality pm10: ").append(daily.airQuality!!.pm10).append("\n")
                builder.append("Air Quality pm25: ").append(daily.airQuality!!.pm25).append("\n")
                builder.append("Air Quality so2: ").append(daily.airQuality!!.so2).append("\n")
                builder.append("Air Quality coAqi: ").append(daily.airQuality!!.coAqi).append("\n")
                builder.append("Air Quality no2Aqi: ").append(daily.airQuality!!.no2Aqi).append("\n")
                builder.append("Air Quality o3Aqi: ").append(daily.airQuality!!.o3Aqi).append("\n")
                builder.append("Air Quality pm10Aqi: ").append(daily.airQuality!!.pm10Aqi).append("\n")
                builder.append("Air Quality pm25Aqi: ").append(daily.airQuality!!.pm25Aqi).append("\n")
                builder.append("Air Quality so2Aqi: ").append(daily.airQuality!!.so2Aqi).append("\n")
            } else {
                builder.append("Air Quality: null\n")
            }
        }

        builder.append("=============\n")

        for (hourly in weatherSpec.hourly) {
            builder.append("-------------\n")
            builder.append("-->Hour: ").append(sdf.format(Date(hourly.timestamp * 1000L))).append("\n")
            builder.append("Max Temp: ").append(hourly.temp).append(" K\n")
            builder.append("Condition Code: ").append(hourly.conditionCode).append("\n")
            builder.append("Humidity: ").append(hourly.humidity).append("\n")
            builder.append("Wind Speed: ").append(hourly.windSpeed).append(" kmph\n")
            builder.append("Wind Direction: ").append(hourly.windDirection).append(" deg\n")
            builder.append("UV Index: ").append(hourly.uvIndex).append("\n")
            builder.append("Precip Probability: ").append(hourly.precipProbability).append(" %\n")
        }

        return builder.toString()
    }

    companion object {
        private val PREF_CACHED_WEATHER: String = "pref_cached_weather_"
    }
}
