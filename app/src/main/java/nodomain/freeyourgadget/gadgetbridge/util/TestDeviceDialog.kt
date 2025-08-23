package nodomain.freeyourgadget.gadgetbridge.util

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.text.Editable
import android.text.InputFilter
import android.text.Spanned
import android.text.TextWatcher
import android.util.Pair
import android.view.View
import android.widget.AdapterView
import android.widget.Toast
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.adapter.SpinnerWithIconAdapter
import nodomain.freeyourgadget.gadgetbridge.adapter.SpinnerWithIconItem
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.databinding.DialogTestDeviceBinding
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceManager
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.util.Random
import java.util.TreeMap

object TestDeviceDialog {
    private val LOG: Logger = LoggerFactory.getLogger(TestDeviceDialog::class.java)

    fun show(context: Activity, macAddress: String?, onSelection: Callback) {
        val allDevices: MutableMap<String, Pair<Long, Int>> = getAllSupportedDevices(context)

        val binding = DialogTestDeviceBinding.inflate(context.layoutInflater)

        // help the user to input a properly formated MAC - see BluetoothAdapter.checkBluetoothAddress
        // for banglejs builds: also support pebble emulator addresses
        binding.macEditText.filters = arrayOf(object : InputFilter {
            override fun filter(
                source: CharSequence,
                start: Int, end: Int,
                dest: Spanned,
                dstart: Int, dend: Int
            ): CharSequence? {
                val builder = StringBuilder()
                for (i in start..<end) {
                    val c = source[i]
                    if (('0' <= c && c <= '9') || ('A' <= c && c <= 'F') || c == ':') {
                        builder.append(c)
                    } else if ('a' <= c && c <= 'f') {
                        builder.append((c.code - 'a'.code + 'A'.code).toChar())
                    } else if (BuildConfig.INTERNET_ACCESS) {
                        builder.append(c)
                    } else if (c == '-') {
                        builder.append(':')
                    }
                }
                return builder
            }
        })

        var selectedTestDeviceMAC = macAddress ?: randomMac()
        binding.macEditText.setText(selectedTestDeviceMAC)
        binding.macEditText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(charSequence: CharSequence?, i: Int, i1: Int, i2: Int) {
            }

            override fun onTextChanged(charSequence: CharSequence?, i: Int, i1: Int, i2: Int) {
            }

            override fun afterTextChanged(editable: Editable) {
                selectedTestDeviceMAC = editable.toString()
            }
        })

        var selectedTestDeviceKey = -1L

        val deviceListArray = allDevices.entries
            .map { SpinnerWithIconItem(it.key, it.value.first, it.value.second) }
            .toCollection(ArrayList())

        val deviceListAdapter = SpinnerWithIconAdapter(
            context,
            R.layout.spinner_with_image_layout, R.id.spinner_item_text, deviceListArray
        )
        binding.deviceTypeDropdown.setAdapter(deviceListAdapter)
        binding.deviceTypeDropdown.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>, view: View?, pos: Int, id: Long) {
                val selectedItem = parent.getItemAtPosition(pos) as SpinnerWithIconItem
                selectedTestDeviceKey = selectedItem.getId()
            }

            override fun onNothingSelected(arg0: AdapterView<*>?) {
            }
        }

        MaterialAlertDialogBuilder(context)
            .setCancelable(true)
            .setTitle(R.string.add_test_device)
            .setView(binding.root)
            .setPositiveButton(R.string.ok) { dialog, which ->
                onSelection.onDeviceSelected(
                    binding.macEditText.text.toString(),
                    DeviceType.entries[selectedTestDeviceKey.toInt()]
                )
            }
            .setNegativeButton(R.string.Cancel) { dialog, which -> }
            .show()
    }

    fun getAllSupportedDevices(context: Context): MutableMap<String, Pair<Long, Int>> {
        var newMap = LinkedHashMap<String, Pair<Long, Int>>(1)
        for (deviceType in DeviceType.entries) {
            val coordinator = deviceType.getDeviceCoordinator()
            val icon = coordinator.getDefaultIconResource()
            var name = context.getString(coordinator.getDeviceNameResource())
            if (!name.startsWith(coordinator.getManufacturer())) {
                name += " (" + coordinator.getManufacturer() + ")"
            }
            val deviceId = deviceType.ordinal.toLong()
            newMap.put(name, Pair<Long, Int>(deviceId, icon))
        }

        val sortedMap = TreeMap<String, Pair<Long, Int>>(String.CASE_INSENSITIVE_ORDER)
        sortedMap.putAll(newMap)
        newMap = LinkedHashMap<String, Pair<Long, Int>>(sortedMap.size + 3)
        newMap.put(
            context.getString(R.string.widget_settings_select_device_title),
            Pair<Long, Int>(-1, R.drawable.ic_device_unknown)
        )
        newMap.put(
            context.getString(R.string.devicetype_scannable),
            Pair<Long, Int>(DeviceType.SCANNABLE.ordinal.toLong(), R.drawable.ic_device_scannable)
        )
        newMap.put(
            context.getString(R.string.devicetype_ble_gatt_client),
            Pair<Long, Int>(DeviceType.BLE_GATT_CLIENT.ordinal.toLong(), R.drawable.ic_device_scannable)
        )

        newMap.putAll(sortedMap)

        return newMap
    }

    private fun randomMac(): String {
        val random = Random()
        return String.format(
            "%02X:%02X:%02X:%02X:%02X:%02X",
            random.nextInt(0xff),
            random.nextInt(0xff),
            random.nextInt(0xff),
            random.nextInt(0xff),
            random.nextInt(0xff),
            random.nextInt(0xff)
        )
    }

    fun createTestDevice(
        context: Context,
        deviceType: DeviceType,
        deviceMac: String,
        deviceName: String?
    ) {

        var deviceName = deviceName
        if (deviceName == null) {
            val deviceNameResource = deviceType.getDeviceCoordinator().getDeviceNameResource()
            deviceName = if (deviceNameResource == 0) {
                deviceType.name
            } else {
                context.getString(deviceNameResource)
            }
        }

        try {
            GBApplication.acquireDB().use { db ->
                val daoSession = db.getDaoSession()
                val gbDevice = GBDevice(deviceMac, deviceName, "", null, deviceType)
                gbDevice.firmwareVersion = "N/A"
                gbDevice.firmwareVersion2 = "N/A"

                //this causes the attributes (fw version) to be stored as well. Not much useful, but still...
                gbDevice.setState(GBDevice.State.INITIALIZED)

                DBHelper.getDevice(gbDevice, daoSession) //the addition happens here

                val refreshIntent = Intent(DeviceManager.ACTION_REFRESH_DEVICELIST)
                LocalBroadcastManager.getInstance(context).sendBroadcast(refreshIntent)
                GB.toast(context, "Added test device: $deviceName", Toast.LENGTH_SHORT, GB.INFO)
            }
        } catch (e: Exception) {
            LOG.error("Error accessing database", e)
        }
    }

    interface Callback {
        fun onDeviceSelected(address: String, deviceType: DeviceType)
    }
}
