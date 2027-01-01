package edu.amrita.amritacafe.activities

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.preference.PreferenceManager
import edu.amrita.amritacafe.databinding.ActivitySettingsBinding
import edu.amrita.amritacafe.settings.Configuration
import java.util.ArrayList
import java.util.HashSet
import java.util.Collections
import android.util.Log
import edu.amrita.amritacafe.R
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.Socket
import java.net.InetSocketAddress
import edu.amrita.amritacafe.printer.escpos.EscPosBuilder
import edu.amrita.amritacafe.printer.SocketHelper
import edu.amrita.amritacafe.printer.bluetooth.BluetoothRawPrinter
import edu.amrita.amritacafe.menu.MenuItem
import edu.amrita.amritacafe.menu.RegularOrderItem
import edu.amrita.amritacafe.model.Order
import edu.amrita.amritacafe.printer.writer.CashierReceiptWriter
import edu.amrita.amritacafe.printer.writer.KitchenWriter
import edu.amrita.amritacafe.printer.writer.ReceiptWriter
import edu.amrita.amritacafe.CloudStorage.MenuSync
import edu.amrita.amritacafe.CloudStorage.OfflineOrderSync
import edu.amrita.amritacafe.CloudStorage.getOrderScriptUrl
import edu.amrita.amritacafe.IO.getListOfMenu
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SettingsActivity : AppCompatActivity(), AdapterView.OnItemSelectedListener {
    private lateinit var pref: SharedPreferences
    private lateinit var configuration: Configuration
    private lateinit var binding: ActivitySettingsBinding
    private var bluetoothAdapter: BluetoothAdapter? = null
    private var targetBluetoothIndex: Int = 1

    private val discoveredDevices = HashSet<BluetoothDevice>()
    private val receiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    @Suppress("DEPRECATION")
                    val device: BluetoothDevice? = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    if (device != null) {
                        Log.d("BT_SCAN", "Found: ${device.name ?: "Unknown"} (${device.address})")
                        discoveredDevices.add(device)
                    }
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                    Log.d("BT_SCAN", "Discovery Finished")
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Initialize ViewBinding
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        supportActionBar?.hide()

        pref = PreferenceManager.getDefaultSharedPreferences(this)
        configuration = Configuration(pref)

        with(binding) {
            // Hide the Menu Selection UI as it is now in MainActivity
            textViewLabel.visibility = View.GONE
            sheetSpinner.visibility = View.GONE
            refreshButton.visibility = View.GONE
            progressBar.visibility = View.GONE
            textViewError.visibility = View.GONE

            // Bind Views
            receiptIpET.setText(configuration.receiptPrinterIP)
            kitchenIpET.setText(configuration.kitchenPrinterIP)

            receiptIpET.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val ip = s?.toString()?.trim() ?: ""
                    if (ip.isNotEmpty()) {
                        configuration.receiptPrinterIP = ip
                    }
                }
            })

            kitchenIpET.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val ip = s?.toString()?.trim() ?: ""
                    if (ip.isNotEmpty()) {
                        configuration.kitchenPrinterIP = ip
                    }
                }
            })

            testingCheckBox.isChecked = configuration.testing
            testingCheckBox.setOnCheckedChangeListener { _, isChecked ->
                configuration.testing = isChecked
            }

            rangeFromET.setText(configuration.rangeFrom.toString())
            rangeToET.setText(configuration.rangeTo.toString())
            tabletNameET.setText(configuration.tabletName)
            currentOrderNumberET.setText(configuration.currentOrderNumber.toString())

            columnNumbersET.setText(configuration.columnsLandscape.toString())
            columnNumbersPortraitET.setText(configuration.columnsPortrait.toString())

            betaUpdatesCheckBox.isChecked = configuration.betaUpdates
            betaUpdatesCheckBox.setOnCheckedChangeListener { _, isChecked ->
                configuration.betaUpdates = isChecked
                if (!isChecked) {
                    Toast.makeText(this@SettingsActivity, "Checking for the standard build...", Toast.LENGTH_SHORT).show()
                    UpdateChecker.checkForStandardVersion(this@SettingsActivity) { offeredSwitch ->
                        if (!offeredSwitch) {
                            runOnUiThread {
                                Toast.makeText(this@SettingsActivity, "You're already on the standard build.", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }

            printAmmaQuoteCheckBox.isChecked = configuration.printAmmaQuote
            printAmmaQuoteCheckBox.setOnCheckedChangeListener { _, isChecked ->
                configuration.printAmmaQuote = isChecked
            }

            try {
                val packageInfo = packageManager.getPackageInfo(packageName, 0)
                val vCode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                    packageInfo.longVersionCode
                } else {
                    @Suppress("DEPRECATION")
                    packageInfo.versionCode
                }
                val vName = packageInfo.versionName
                versionInfoTV.text = "Current Version: $vName ($vCode)"
            } catch (e: Exception) {
                versionInfoTV.text = "Version: Unknown"
            }

            bluetoothET.setText(configuration.bluetoothName)

            pairButton.setOnClickListener {
                showBluetoothDeviceSelector(1)
            }

            testBluetoothButton.setOnClickListener {
                testBluetoothPrinterConnection(1, testBluetoothButton)
            }

            val paperOptions = listOf(
                "80mm (Standard / Wide)",
                "58mm (Small / Pocket)"
            )
            val paperAdapter = ArrayAdapter(
                this@SettingsActivity,
                R.layout.spinner_item_settings,
                paperOptions
            )
            paperAdapter.setDropDownViewResource(R.layout.spinner_dropdown_item)
            bluetoothPaperSizeSpinner.adapter = paperAdapter
            bluetoothPaperSizeSpinner.setSelection(configuration.bluetoothPaperSize)
            bluetoothPaperSizeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    configuration.bluetoothPaperSize = position
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }

            // Bluetooth Printer 2
            bluetooth2ET.setText(configuration.bluetooth2Name)

            pairButton2.setOnClickListener {
                showBluetoothDeviceSelector(2)
            }

            testBluetooth2Button.setOnClickListener {
                testBluetoothPrinterConnection(2, testBluetooth2Button)
            }

            val paperAdapter2 = ArrayAdapter(
                this@SettingsActivity,
                R.layout.spinner_item_settings,
                paperOptions
            )
            paperAdapter2.setDropDownViewResource(R.layout.spinner_dropdown_item)
            bluetooth2PaperSizeSpinner.adapter = paperAdapter2
            bluetooth2PaperSizeSpinner.setSelection(configuration.bluetooth2PaperSize)
            bluetooth2PaperSizeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    configuration.bluetooth2PaperSize = position
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }

            // Destination Spinners
            updateReceiptSpinner()
            updateKitchenSpinner()

            // Workflow Mode Spinner setup
            val modeOptions = listOf(
                "Order Mode (Table/Counter)",
                "Cashier Mode (Payments & Change)"
            )
            val modeAdapter = ArrayAdapter(
                this@SettingsActivity,
                R.layout.spinner_item_settings,
                modeOptions
            )
            modeAdapter.setDropDownViewResource(R.layout.spinner_dropdown_item)
            modeSpinner.adapter = modeAdapter
            modeSpinner.setSelection(configuration.workflowMode)
            updateKitchenVisibility(configuration.workflowMode)
            modeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    configuration.workflowMode = position
                    configuration.mode = position
                    updateKitchenVisibility(position)
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }

            testWifi1Button.setOnClickListener {
                val ip = receiptIpET.text.toString().trim()
                if (ip.isNotEmpty()) {
                    configuration.receiptPrinterIP = ip
                }
                testPrinterConnection(ip, testWifi1Button, "Wi-Fi / LAN 1")
            }

            testWifi2Button.setOnClickListener {
                val ip = kitchenIpET.text.toString().trim()
                if (ip.isNotEmpty()) {
                    configuration.kitchenPrinterIP = ip
                }
                testPrinterConnection(ip, testWifi2Button, "Wi-Fi / LAN 2")
            }

            // Receipt Font Scaling & Margin Controls
            fun updateReceiptViews() {
                receiptFontLargeTv.text = "Large: ${configuration.receiptLargeTextScale}x"
                receiptFontSmallTv.text = "Small: ${configuration.receiptSmallTextScale}x"
                receiptMarginBeforeTv.text = "Before: ${configuration.receiptMarginFeedBefore}"
                receiptMarginAfterTv.text = "After: ${configuration.receiptMarginFeedAfter}"
            }
            receiptFontLargeMinusBtn.setOnClickListener {
                configuration.receiptLargeTextScale = (configuration.receiptLargeTextScale - 1).coerceAtLeast(1)
                updateReceiptViews()
            }
            receiptFontLargePlusBtn.setOnClickListener {
                configuration.receiptLargeTextScale = (configuration.receiptLargeTextScale + 1).coerceAtMost(4)
                updateReceiptViews()
            }
            receiptFontSmallMinusBtn.setOnClickListener {
                configuration.receiptSmallTextScale = (configuration.receiptSmallTextScale - 1).coerceAtLeast(1)
                updateReceiptViews()
            }
            receiptFontSmallPlusBtn.setOnClickListener {
                configuration.receiptSmallTextScale = (configuration.receiptSmallTextScale + 1).coerceAtMost(3)
                updateReceiptViews()
            }
            receiptMarginBeforeMinusBtn.setOnClickListener {
                configuration.receiptMarginFeedBefore = (configuration.receiptMarginFeedBefore - 1).coerceAtLeast(0)
                updateReceiptViews()
            }
            receiptMarginBeforePlusBtn.setOnClickListener {
                configuration.receiptMarginFeedBefore = (configuration.receiptMarginFeedBefore + 1).coerceAtMost(10)
                updateReceiptViews()
            }
            receiptMarginAfterMinusBtn.setOnClickListener {
                configuration.receiptMarginFeedAfter = (configuration.receiptMarginFeedAfter - 1).coerceAtLeast(0)
                updateReceiptViews()
            }
            receiptMarginAfterPlusBtn.setOnClickListener {
                configuration.receiptMarginFeedAfter = (configuration.receiptMarginFeedAfter + 1).coerceAtMost(10)
                updateReceiptViews()
            }
            updateReceiptViews()

            testReceiptPrintBtn.setOnClickListener {
                testReceiptPrint()
            }

            // Kitchen Font Scaling & Margin Controls
            fun updateKitchenViews() {
                kitchenFontLargeTv.text = "Large: ${configuration.kitchenLargeTextScale}x"
                kitchenFontSmallTv.text = "Small: ${configuration.kitchenSmallTextScale}x"
                kitchenMarginBeforeTv.text = "Before: ${configuration.kitchenMarginFeedBefore}"
                kitchenMarginAfterTv.text = "After: ${configuration.kitchenMarginFeedAfter}"
            }
            kitchenFontLargeMinusBtn.setOnClickListener {
                configuration.kitchenLargeTextScale = (configuration.kitchenLargeTextScale - 1).coerceAtLeast(1)
                updateKitchenViews()
            }
            kitchenFontLargePlusBtn.setOnClickListener {
                configuration.kitchenLargeTextScale = (configuration.kitchenLargeTextScale + 1).coerceAtMost(4)
                updateKitchenViews()
            }
            kitchenFontSmallMinusBtn.setOnClickListener {
                configuration.kitchenSmallTextScale = (configuration.kitchenSmallTextScale - 1).coerceAtLeast(1)
                updateKitchenViews()
            }
            kitchenFontSmallPlusBtn.setOnClickListener {
                configuration.kitchenSmallTextScale = (configuration.kitchenSmallTextScale + 1).coerceAtMost(3)
                updateKitchenViews()
            }
            kitchenMarginBeforeMinusBtn.setOnClickListener {
                configuration.kitchenMarginFeedBefore = (configuration.kitchenMarginFeedBefore - 1).coerceAtLeast(0)
                updateKitchenViews()
            }
            kitchenMarginBeforePlusBtn.setOnClickListener {
                configuration.kitchenMarginFeedBefore = (configuration.kitchenMarginFeedBefore + 1).coerceAtMost(10)
                updateKitchenViews()
            }
            kitchenMarginAfterMinusBtn.setOnClickListener {
                configuration.kitchenMarginFeedAfter = (configuration.kitchenMarginFeedAfter - 1).coerceAtLeast(0)
                updateKitchenViews()
            }
            kitchenMarginAfterPlusBtn.setOnClickListener {
                configuration.kitchenMarginFeedAfter = (configuration.kitchenMarginFeedAfter + 1).coerceAtMost(10)
                updateKitchenViews()
            }
            updateKitchenViews()

            testKitchenPrintBtn.setOnClickListener {
                testKitchenPrint()
            }

            forceUpdateMenusBtn.setOnClickListener {
                forceUpdateAllMenus(forceUpdateMenusBtn)
            }

            previewMenuBtn.setOnClickListener {
                showMenuPreviewPicker()
            }

            pushOrdersToSheetsCheckBox.isChecked = configuration.pushOrdersToSheets
            pushOrdersToSheetsCheckBox.setOnCheckedChangeListener { _, isChecked ->
                configuration.pushOrdersToSheets = isChecked
                if (isChecked) {
                    Toast.makeText(this@SettingsActivity, "Orders from this tablet will be pushed to Google Sheets.", Toast.LENGTH_SHORT).show()
                    OfflineOrderSync.syncPendingOrders(this@SettingsActivity, getOrderScriptUrl())
                } else {
                    offerToDiscardPendingQueue()
                }
            }

            viewQueueBtn.setOnClickListener {
                showPendingQueueDialog()
            }

            forcePushQueueBtn.setOnClickListener {
                forcePushQueueNow(forcePushQueueBtn)
            }

            forceCheckUpdateBtn.setOnClickListener {
                forceCheckForUpdates(forceCheckUpdateBtn)
            }

            viewBuildsBtn.setOnClickListener {
                showRecentBuildsDialog()
            }

            viewCrashLogsBtn.setOnClickListener {
                showCrashLogsDialog()
            }
        }
    }

    private fun forceCheckForUpdates(button: android.widget.Button) {
        button.isEnabled = false
        button.text = "Checking..."
        UpdateChecker.checkForUpdates(this, force = true) { updateFound ->
            runOnUiThread {
                button.isEnabled = true
                button.text = "Force Check for Updates"
                if (!updateFound) {
                    Toast.makeText(this, "You're up to date!", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showRecentBuildsDialog() {
        val loadingDialog = AlertDialog.Builder(this)
            .setTitle("Loading builds...")
            .setMessage("Fetching recent builds from GitHub.")
            .setCancelable(false)
            .create()
        loadingDialog.show()

        val currentVersionCode = try {
            val packageInfo = packageManager.getPackageInfo(packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                packageInfo.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                packageInfo.versionCode
            }
        } catch (e: Exception) { -1 }

        UpdateChecker.fetchRecentReleases(
            this,
            onResult = { releases ->
                runOnUiThread {
                    loadingDialog.dismiss()
                    if (releases.isEmpty()) {
                        Toast.makeText(this, "No builds with APKs found.", Toast.LENGTH_SHORT).show()
                        return@runOnUiThread
                    }
                    val labels = releases.map { r ->
                        val kind = if (r.isPrerelease) "BETA" else "STABLE"
                        val current = if (r.versionCode == currentVersionCode) "  (current)" else ""
                        "[$kind] ${r.name}$current\n${r.publishedAt.take(10)}"
                    }.toTypedArray()

                    AlertDialog.Builder(this)
                        .setTitle("Recent Builds")
                        .setItems(labels) { _, which ->
                            confirmDownloadBuild(releases[which])
                        }
                        .setNegativeButton("Close", null)
                        .show()
                }
            },
            onError = { message ->
                runOnUiThread {
                    loadingDialog.dismiss()
                    Toast.makeText(this, "Failed to load builds: $message", Toast.LENGTH_LONG).show()
                }
            }
        )
    }

    private fun confirmDownloadBuild(release: UpdateChecker.ReleaseInfo) {
        val kind = if (release.isPrerelease) "beta" else "standard"
        AlertDialog.Builder(this)
            .setTitle("Install ${release.name}?")
            .setMessage("This will download and install the $kind build \"${release.name}\" (${release.tag}).")
            .setPositiveButton("Download & Install") { _, _ ->
                Toast.makeText(this, "Downloading ${release.name}...", Toast.LENGTH_SHORT).show()
                UpdateChecker.startDownload(this, release.apkUrl)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun forceUpdateAllMenus(button: android.widget.Button) {
        button.isEnabled = false
        button.text = "Updating..."
        MenuSync.forceUpdateAllMenus(this) { result ->
            runOnUiThread {
                button.isEnabled = true
                button.text = "Force Update All Menus"
                if (result.totalMenus == 0) {
                    AlertDialog.Builder(this)
                        .setTitle("Update Failed ❌")
                        .setMessage(result.problem?.let { "This is not an internet problem: $it. Please report it." }
                            ?: "Could not reach the menu server. Check your internet connection and try again.")
                        .setPositiveButton("OK", null)
                        .show()
                } else {
                    val msg = StringBuilder("Updated ${result.successCount} of ${result.totalMenus} menu(s).")
                    if (result.failedMenus.isNotEmpty()) {
                        msg.append("\n\nFailed:\n").append(result.failedMenus.joinToString("\n"))
                    }
                    AlertDialog.Builder(this)
                        .setTitle(if (result.failedMenus.isEmpty()) "All Menus Updated ✅" else "Partially Updated ⚠️")
                        .setMessage(msg.toString())
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
        }
    }

    private fun showMenuPreviewPicker() {
        val cached = pref.getString("cached_sheet_names", "") ?: ""
        val names = cached.split(",").filter { it.isNotBlank() }
        if (names.isEmpty()) {
            Toast.makeText(this, "No menus downloaded yet. Try 'Force Update All Menus' first.", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Select Menu to Preview")
            .setItems(names.toTypedArray()) { _, which ->
                showMenuPreview(names[which])
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showMenuPreview(menuName: String) {
        val fileName = "${menuName.replace("[\\\\/]".toRegex(), "_")}.csv"
        val file = getFileStreamPath(fileName)
        if (!file.exists()) {
            Toast.makeText(this, "Menu file not found for $menuName", Toast.LENGTH_SHORT).show()
            return
        }
        val items = getListOfMenu(file)
        if (items.isEmpty()) {
            Toast.makeText(this, "$menuName has no items", Toast.LENGTH_SHORT).show()
            return
        }
        val lines = mutableListOf<String>()
        var lastCategory = ""
        for (item in items) {
            if (item.category != lastCategory) {
                lines.add("── ${item.category} ──")
                lastCategory = item.category
            }
            lines.add("${item.name}    ₹${item.price.toInt()}")
        }
        val listView = ListView(this)
        listView.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, lines)
        AlertDialog.Builder(this)
            .setTitle("$menuName (${items.size} items)")
            .setView(listView)
            .setPositiveButton("Close", null)
            .show()
    }

    /** Called when pushing is switched off: offer (never force) deleting orders still waiting to upload. */
    private fun offerToDiscardPendingQueue() {
        lifecycleScope.launch {
            val pending = withContext(Dispatchers.IO) { OfflineOrderSync.getPendingCount(applicationContext) }
            if (pending == 0) {
                Toast.makeText(this@SettingsActivity, "This tablet will no longer push orders to Google Sheets.", Toast.LENGTH_SHORT).show()
                return@launch
            }
            AlertDialog.Builder(this@SettingsActivity)
                .setTitle("Pushing to Sheets turned off")
                .setMessage("This tablet still has $pending order(s) waiting to be uploaded.\n\n" +
                        "Delete them? They will never be sent to Google Sheets. This cannot be undone.")
                .setPositiveButton("Delete $pending") { _, _ ->
                    lifecycleScope.launch {
                        val removed = withContext(Dispatchers.IO) { OfflineOrderSync.clearQueue(applicationContext) }
                        Toast.makeText(this@SettingsActivity, "Deleted $removed pending order(s).", Toast.LENGTH_LONG).show()
                    }
                }
                .setNegativeButton("Keep them", null)
                .show()
        }
    }

    private fun showPendingQueueDialog() {
        lifecycleScope.launch {
            val queue = withContext(Dispatchers.IO) { OfflineOrderSync.getPendingQueueSnapshot(applicationContext) }
            showPendingQueueDialog(queue)
        }
    }

    private fun showPendingQueueDialog(queue: List<OfflineOrderSync.PendingSheetsRequest>) {
        if (queue.isEmpty()) {
            Toast.makeText(this, "Queue is empty. Everything is synced with Google Sheets!", Toast.LENGTH_SHORT).show()
            return
        }
        val sdf = SimpleDateFormat("dd MMM, HH:mm:ss", Locale.getDefault())
        val lines = queue.mapIndexed { index, item ->
            val time = sdf.format(Date(item.queuedTime))
            val desc = item.description.ifBlank { "Order data" }
            "${index + 1}. $desc\nQueued: $time   Attempts: ${item.attempts}"
        }
        val listView = ListView(this)
        listView.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, lines)
        AlertDialog.Builder(this)
            .setTitle("Pending Sheets Queue (${queue.size})")
            .setView(listView)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun forcePushQueueNow(button: android.widget.Button) {
        if (!OfflineOrderSync.isPushEnabled(this)) {
            Toast.makeText(this, "Pushing to Google Sheets is turned off for this tablet.", Toast.LENGTH_LONG).show()
            return
        }
        val initialCount = OfflineOrderSync.getPendingCount(this)
        if (initialCount == 0) {
            Toast.makeText(this, "Nothing to push. Queue is already empty!", Toast.LENGTH_SHORT).show()
            return
        }

        button.isEnabled = false
        button.text = "Pushing... ($initialCount pending)"
        OfflineOrderSync.syncPendingOrders(this, getOrderScriptUrl())

        lifecycleScope.launch {
            var lastCount = initialCount
            var elapsedMs = 0
            val maxWaitMs = 180000 // 3 minutes max
            val stepMs = 1500L

            while (elapsedMs < maxWaitMs) {
                delay(stepMs)
                elapsedMs += stepMs.toInt()
                val current = OfflineOrderSync.getPendingCount(this@SettingsActivity)

                if (current == 0) {
                    button.isEnabled = true
                    button.text = "Force Push to Sheets Now"
                    AlertDialog.Builder(this@SettingsActivity)
                        .setTitle("Push Complete ✅")
                        .setMessage("All $initialCount item(s) were successfully pushed to Google Sheets.")
                        .setPositiveButton("OK", null)
                        .show()
                    return@launch
                }

                button.text = "Pushing... ($current pending)"
                // Continuously re-trigger sync so batches keep processing
                OfflineOrderSync.syncPendingOrders(this@SettingsActivity, getOrderScriptUrl())
            }

            button.isEnabled = true
            button.text = "Force Push to Sheets Now"
            val finalCount = OfflineOrderSync.getPendingCount(this@SettingsActivity)
            val pushed = initialCount - finalCount
            AlertDialog.Builder(this@SettingsActivity)
                .setTitle(if (pushed > 0) "Partially Pushed ⚠️" else "Push Paused ❌")
                .setMessage("$pushed of $initialCount item(s) pushed.\n$finalCount remaining in queue.\n\nThe app will continue uploading automatically in the background.")
                .setPositiveButton("OK", null)
                .show()
        }
    }

    private fun showCrashLogsDialog() {
        val logs = edu.amrita.amritacafe.crash.CrashHandler.getCrashLogs(this)
        if (logs.isBlank()) {
            Toast.makeText(this, "No crashes recorded! App is healthy. ✓", Toast.LENGTH_SHORT).show()
            return
        }

        val textView = android.widget.TextView(this).apply {
            text = logs
            setPadding(32, 16, 32, 16)
            textSize = 12f
            setTextIsSelectable(true)
            typeface = android.graphics.Typeface.MONOSPACE
        }
        val scrollView = android.widget.ScrollView(this).apply {
            addView(textView)
        }

        AlertDialog.Builder(this)
            .setTitle("Crash Diagnostics")
            .setView(scrollView)
            .setPositiveButton("Close", null)
            .setNeutralButton("Clear Logs") { _, _ ->
                edu.amrita.amritacafe.crash.CrashHandler.clearCrashLogs(this)
                Toast.makeText(this, "Crash logs cleared.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Copy") { _, _ ->
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val clip = android.content.ClipData.newPlainText("Crash Logs", logs)
                clipboard.setPrimaryClip(clip)
                Toast.makeText(this, "Copied to clipboard.", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun updateReceiptSpinner() {
        val bt1Label = if (configuration.bluetoothName.isNotEmpty()) {
            "Bluetooth 1 (${configuration.bluetoothName})"
        } else {
            "Bluetooth 1"
        }
        val bt2Label = if (configuration.bluetooth2Name.isNotEmpty()) {
            "Bluetooth 2 (${configuration.bluetooth2Name})"
        } else {
            "Bluetooth 2"
        }
        val receiptOptions = listOf(
            "Wi-Fi / LAN 1",
            "Wi-Fi / LAN 2",
            bt1Label,
            bt2Label,
            "None (Disabled)"
        )
        val receiptAdapter = ArrayAdapter(
            this@SettingsActivity,
            R.layout.spinner_item_settings,
            receiptOptions
        )
        receiptAdapter.setDropDownViewResource(R.layout.spinner_dropdown_item)
        binding.receiptDestinationSpinner.adapter = receiptAdapter
        val current = configuration.receiptPrinterTarget.coerceIn(0, receiptOptions.size - 1)
        binding.receiptDestinationSpinner.setSelection(current)
        binding.receiptDestinationSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                configuration.receiptPrinterTarget = position
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun updateKitchenSpinner() {
        val bt1Label = if (configuration.bluetoothName.isNotEmpty()) {
            "Bluetooth 1 (${configuration.bluetoothName})"
        } else {
            "Bluetooth 1"
        }
        val bt2Label = if (configuration.bluetooth2Name.isNotEmpty()) {
            "Bluetooth 2 (${configuration.bluetooth2Name})"
        } else {
            "Bluetooth 2"
        }
        val kitchenOptions = listOf(
            "Wi-Fi / LAN 2",
            "Wi-Fi / LAN 1",
            bt1Label,
            bt2Label,
            "None (Disabled)"
        )
        val kitchenAdapter = ArrayAdapter(
            this@SettingsActivity,
            R.layout.spinner_item_settings,
            kitchenOptions
        )
        kitchenAdapter.setDropDownViewResource(R.layout.spinner_dropdown_item)
        binding.kitchenDestinationSpinner.adapter = kitchenAdapter
        val current = configuration.kitchenPrinterTarget.coerceIn(0, kitchenOptions.size - 1)
        binding.kitchenDestinationSpinner.setSelection(current)
        binding.kitchenDestinationSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                configuration.kitchenPrinterTarget = position
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun updateKitchenVisibility(mode: Int) {
        val isOrderMode = (mode == Configuration.MODE_ORDER_TAKER)
        binding.kitchenPrinterLabel.visibility = if (isOrderMode) View.VISIBLE else View.GONE
        binding.kitchenDestinationSpinner.visibility = if (isOrderMode) View.VISIBLE else View.GONE
    }

    private fun testPrinterConnection(ipAddress: String, button: android.widget.Button, printerLabel: String) {
        val cleanIp = ipAddress.removePrefix("TCP:").trim()
        val parts = cleanIp.split(":")
        val host = parts[0].trim()
        val port = if (parts.size > 1) parts[1].toIntOrNull() ?: 9100 else 9100

        if (host.isEmpty()) {
            Toast.makeText(this, "Please enter an IP address first", Toast.LENGTH_SHORT).show()
            return
        }

        button.isEnabled = false
        button.text = "Testing..."

        lifecycleScope.launch(Dispatchers.IO) {
            var success = false
            var errorMsg = ""
            val startTime = System.currentTimeMillis()

            try {
                SocketHelper.createBoundSocket(this@SettingsActivity).use { socket ->
                    socket.connect(InetSocketAddress(host, port), 2500)
                    success = socket.isConnected
                }
            } catch (e: Exception) {
                errorMsg = e.localizedMessage ?: e.message ?: "Connection timed out"
            }

            val elapsed = System.currentTimeMillis() - startTime

            withContext(Dispatchers.Main) {
                button.isEnabled = true
                button.text = "Test"

                if (success) {
                    AlertDialog.Builder(this@SettingsActivity)
                        .setTitle("$printerLabel Online! \u2705")
                        .setMessage("Successfully connected to $host:$port in ${elapsed}ms.\n\nWould you like to print a test ticket?")
                        .setPositiveButton("Print Test") { _, _ ->
                            printTestTicket(host, port)
                        }
                        .setNegativeButton("OK", null)
                        .show()
                } else {
                    AlertDialog.Builder(this@SettingsActivity)
                        .setTitle("$printerLabel Unreachable \u274C")
                        .setMessage("Could not connect to $host:$port.\n\nError: $errorMsg\n\nPlease check:\n1. Tablet is connected to router Wi-Fi\n2. Printer is turned ON\n3. IP address matches printer self-test sheet")
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
        }
    }

    private fun printTestTicket(host: String, port: Int) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val data = EscPosBuilder()
                    .alignCenter()
                    .textSize(2, 2)
                    .bold(true)
                    .line("AMRITA CAFE")
                    .textSize(1, 1)
                    .bold(false)
                    .line("Printer Test Successful")
                    .line("IP: $host:$port")
                    .horizontalLine('-', 42)
                    .cut(1)
                    .build()

                SocketHelper.createBoundSocket(this@SettingsActivity).use { socket ->
                    socket.connect(InetSocketAddress(host, port), 3000)
                    socket.getOutputStream().use { out ->
                        out.write(data)
                        out.flush()
                    }
                }
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@SettingsActivity, "Test ticket printed!", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@SettingsActivity, "Print failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun testBluetoothPrinterConnection(target: Int, button: android.widget.Button) {
        val address = if (target == 2) configuration.bluetooth2Address else configuration.bluetoothAddress
        val name = if (target == 2) {
            configuration.bluetooth2Name.ifEmpty { "Bluetooth Printer 2" }
        } else {
            configuration.bluetoothName.ifEmpty { "Bluetooth Printer 1" }
        }
        val is80mm = if (target == 2) configuration.isBluetooth280mm else configuration.isBluetooth80mm

        if (address.isEmpty()) {
            Toast.makeText(this, "Please select Bluetooth Printer $target first", Toast.LENGTH_SHORT).show()
            return
        }

        button.isEnabled = false
        button.text = "Testing..."

        lifecycleScope.launch(Dispatchers.IO) {
            var success = false
            var errorMsg = ""
            val startTime = System.currentTimeMillis()

            try {
                val bluetoothManager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
                val adapter = bluetoothManager.adapter
                if (adapter == null || !adapter.isEnabled) {
                    throw Exception("Bluetooth is disabled on tablet")
                }
                val device = adapter.getRemoteDevice(address)
                val uuid = java.util.UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
                val socket = device.createRfcommSocketToServiceRecord(uuid)
                adapter.cancelDiscovery()
                socket.connect()
                success = socket.isConnected
                socket.close()
            } catch (e: Exception) {
                errorMsg = e.localizedMessage ?: e.message ?: "Connection failed"
            }

            val elapsed = System.currentTimeMillis() - startTime

            withContext(Dispatchers.Main) {
                button.isEnabled = true
                button.text = "Test"

                if (success) {
                    AlertDialog.Builder(this@SettingsActivity)
                        .setTitle("$name Online! \u2705")
                        .setMessage("Successfully connected to $name ($address) in ${elapsed}ms.\n\nWould you like to print a test ticket?")
                        .setPositiveButton("Print Test") { _, _ ->
                            printBluetoothTestTicket(address, name, is80mm)
                        }
                        .setNegativeButton("OK", null)
                        .show()
                } else {
                    AlertDialog.Builder(this@SettingsActivity)
                        .setTitle("$name Unreachable \u274C")
                        .setMessage("Could not connect to $name ($address).\n\nError: $errorMsg\n\nPlease check:\n1. Printer is turned ON and nearby\n2. Bluetooth is paired in Android Settings\n3. No other device is currently connected to the printer")
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun printBluetoothTestTicket(address: String, name: String, is80mm: Boolean) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val cols = if (is80mm) 42 else 30
                val data = EscPosBuilder()
                    .alignCenter()
                    .textSize(2, 2)
                    .bold(true)
                    .line("AMRITA CAFE")
                    .textSize(1, 1)
                    .bold(false)
                    .line("Bluetooth Test Successful")
                    .line(name)
                    .line(address)
                    .horizontalLine('-', cols)
                    .cut(1)
                    .build()

                val printed = BluetoothRawPrinter.print(address, data)
                withContext(Dispatchers.Main) {
                    if (printed) {
                        Toast.makeText(this@SettingsActivity, "Test ticket printed!", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this@SettingsActivity, "Print failed to send data", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@SettingsActivity, "Print failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun showBluetoothDeviceSelector(target: Int) {
        targetBluetoothIndex = target
        val bluetoothManager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        bluetoothAdapter = bluetoothManager.adapter
        
        if (bluetoothAdapter == null) {
            Toast.makeText(this, "Bluetooth not supported", Toast.LENGTH_SHORT).show()
            return
        }

        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.ACCESS_FINE_LOCATION)
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

        val missingPermissions = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missingPermissions.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missingPermissions.toTypedArray(), 123)
            return
        }

        val adapter = bluetoothAdapter
        if (adapter == null) {
            Toast.makeText(this, "Bluetooth is not supported on this device", Toast.LENGTH_SHORT).show()
            return
        }

        if (!adapter.isEnabled) {
            Toast.makeText(this, "Enable Bluetooth first", Toast.LENGTH_SHORT).show()
            return
        }

        val bondedDevices: Set<BluetoothDevice> = adapter.bondedDevices ?: emptySet()
        val initialList = ArrayList<BluetoothDevice>(bondedDevices)
        val initialStrings = initialList.map { "${it.name ?: "Unknown"}\n${it.address} (Paired)" }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Select Bluetooth Printer $target")
            .setItems(initialStrings) { _, which ->
                val selectedDevice = initialList[which]
                saveSelectedDevice(selectedDevice, target)
            }
            .setNeutralButton("Scan for New Devices") { _, _ ->
                startDiscoveryFlow()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    @SuppressLint("MissingPermission")
    private fun saveSelectedDevice(selectedDevice: BluetoothDevice, target: Int) {
        val devName = selectedDevice.name ?: "Unknown"
        val devNameLower = devName.lowercase()
        val is58 = devNameLower.contains("58") || devNameLower.contains("pt-280")
        val is80 = devNameLower.contains("80") || devNameLower.contains("307") || devNameLower.contains("kp") || devNameLower.contains("pos-80")
        val detectedPaperSize = if (is58) Configuration.PAPER_SIZE_58MM else Configuration.PAPER_SIZE_80MM

        if (target == 2) {
            binding.bluetooth2ET.setText(devName)
            configuration.bluetooth2Name = devName
            configuration.bluetooth2Address = selectedDevice.address
            if (is58 || is80) {
                configuration.bluetooth2PaperSize = detectedPaperSize
                binding.bluetooth2PaperSizeSpinner.setSelection(detectedPaperSize)
            }
        } else {
            binding.bluetoothET.setText(devName)
            configuration.bluetoothName = devName
            configuration.bluetoothAddress = selectedDevice.address
            if (is58 || is80) {
                configuration.bluetoothPaperSize = detectedPaperSize
                binding.bluetoothPaperSizeSpinner.setSelection(detectedPaperSize)
            }
        }

        updateReceiptSpinner()
        updateKitchenSpinner()
        Toast.makeText(this, "Saved: $devName", Toast.LENGTH_SHORT).show()
    }

    @SuppressLint("MissingPermission")
    private fun startDiscoveryFlow() {
        if (bluetoothAdapter == null) return

        // 1. Check Permissions
        val permissions = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions.add(Manifest.permission.BLUETOOTH_SCAN)
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            permissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }

        val missing = permissions.filter { 
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED 
        }

        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), 1001)
            return
        }

        val adapter = bluetoothAdapter
        if (adapter == null) {
            Toast.makeText(this, "Bluetooth is not supported on this device", Toast.LENGTH_SHORT).show()
            return
        }

        // 2. Check if Enabled
        if (!adapter.isEnabled) {
            Toast.makeText(this, "Bluetooth is disabled. Please enable it.", Toast.LENGTH_SHORT).show()
            return
        }

        // 3. System Location check
        val locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val isLocationEnabled = try {
            locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                    locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        } catch (e: Exception) {
            false
        }

        if (!isLocationEnabled) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // On Android 12+, we might not need GPS if using neverForLocation flag
                Log.d("BT_SCAN", "Location disabled, but continuing on API 31+")
            } else {
                Toast.makeText(this, "Please pull down the notification bar and ENABLE Location/GPS to scan.", Toast.LENGTH_LONG).show()
                return
            }
        }

        // 4. Start Scan
        if (adapter.isDiscovering) {
            adapter.cancelDiscovery()
        }

        discoveredDevices.clear()
        discoveredDevices.addAll(adapter.bondedDevices ?: emptySet())
        
        val filter = IntentFilter()
        filter.addAction(BluetoothDevice.ACTION_FOUND)
        filter.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        registerReceiver(receiver, filter)
        
        val success = adapter.startDiscovery()
        if (!success) {
            Toast.makeText(this, "Failed to start scanning. Is Bluetooth on?", Toast.LENGTH_SHORT).show()
            return
        }

        val progressDialog = AlertDialog.Builder(this)
            .setTitle("Scanning for Printers...")
            .setMessage("Looking for nearby Bluetooth devices. This will take 10 seconds.")
            .setNegativeButton("Cancel") { _, _ ->
                bluetoothAdapter?.cancelDiscovery()
            }
            .create()

        progressDialog.show()

        Handler(Looper.getMainLooper()).postDelayed({
            if (!isFinishing) {
                progressDialog.dismiss()
                bluetoothAdapter?.cancelDiscovery()
                try {
                    unregisterReceiver(receiver)
                } catch (e: Exception) {}
                showResultsDialog()
            }
        }, 10000)
    }

    @SuppressLint("MissingPermission")
    private fun showResultsDialog() {
        val deviceList = ArrayList<BluetoothDevice>(discoveredDevices)
        if (deviceList.size > 1) {
            Collections.sort(deviceList) { a: BluetoothDevice, b: BluetoothDevice ->
                val aBonded = if (a.bondState == BluetoothDevice.BOND_BONDED) 0 else 1
                val bBonded = if (b.bondState == BluetoothDevice.BOND_BONDED) 0 else 1
                aBonded - bBonded
            }
        }

        if (deviceList.isEmpty()) {
            Toast.makeText(this, "No devices found. Make sure the printer is in pairing mode.", Toast.LENGTH_LONG).show()
            return
        }

        val deviceStrings = deviceList
            .filter { it.name != null && it.name.isNotEmpty() }
            .map { 
                val status = when(it.bondState) {
                    BluetoothDevice.BOND_BONDED -> "(Paired)"
                    BluetoothDevice.BOND_BONDING -> "(Pairing...)"
                    else -> "(Unpaired)"
                }
                "${it.name}\n${it.address} $status"
            }.toTypedArray()

        if (deviceStrings.isEmpty()) {
            Toast.makeText(this, "No named devices found. Ensure the printer is on and nearby.", Toast.LENGTH_LONG).show()
            return
        }

        AlertDialog.Builder(this)
            .setTitle("Found Bluetooth Printers")
            .setItems(deviceStrings) { _, which ->
                // We need the original device from the filtered list
                val filteredList = deviceList.filter { it.name != null && it.name.isNotEmpty() }
                val selectedDevice = filteredList[which]
                
                if (selectedDevice.bondState == BluetoothDevice.BOND_NONE) {
                    Toast.makeText(this, "Initiating pairing with ${selectedDevice.name}...", Toast.LENGTH_SHORT).show()
                    selectedDevice.createBond()
                }

                saveSelectedDevice(selectedDevice, targetBluetoothIndex)
            }
            .setNegativeButton("Close", null)
            .show()
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(receiver)
        } catch (e: Exception) {}
    }

    override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) {
        // val item = parent.getItemAtPosition(position).toString()
        configuration.mode = position
    }

    override fun onNothingSelected(parent: AdapterView<*>?) {}

    override fun onPause() {
        super.onPause()
        with(binding) {
            configuration.apply {
                val tName = tabletNameET.text.toString().trim()
                if (tName.isNotEmpty()) {
                    tabletName = tName
                }
                currentOrderNumber = currentOrderNumberET.text.toString().trim().toIntOrNull() ?: currentOrderNumber
                kitchenPrinterIP = kitchenIpET.text.toString().trim()
                receiptPrinterIP = receiptIpET.text.toString().trim()
                rangeFrom = rangeFromET.text.toString().trim().toIntOrNull() ?: 1
                rangeTo = rangeToET.text.toString().trim().toIntOrNull() ?: 999
                columnsLandscape = columnNumbersET.text.toString().trim().toIntOrNull() ?: 8
                columnsPortrait = columnNumbersPortraitET.text.toString().trim().toIntOrNull() ?: 4
            }
        }
    }

    private fun testReceiptPrint() {
        val inputIp = binding.receiptIpET.text.toString().trim()
        if (inputIp.isNotEmpty()) {
            configuration.receiptPrinterIP = inputIp
        }
        val target = configuration.receiptPrinterTarget
        if (target == Configuration.RECEIPT_TARGET_NONE) {
            Toast.makeText(this, "Receipt printer is set to None", Toast.LENGTH_SHORT).show()
            return
        }

        binding.testReceiptPrintBtn.isEnabled = false
        binding.testReceiptPrintBtn.text = "Printing..."

        val dummyItems = listOf(
            RegularOrderItem(MenuItem("Psto Om", "Psto Om", 80f, "Cafe"), 1),
            RegularOrderItem(MenuItem("Chai", "Chai", 20f, "Cafe"), 2)
        )
        val dummyOrder = Order(469, dummyItems, System.currentTimeMillis(), "09:30")
        val cols = configuration.getColumnsForTarget(target)
        val isCashier = configuration.workflowMode == Configuration.MODE_CASHIER
        val data = if (isCashier) {
            CashierReceiptWriter(listOf(dummyOrder), configuration).writeToEscPos(cols)
        } else {
            ReceiptWriter(listOf(dummyOrder), configuration).writeToEscPos(cols)
        }

        lifecycleScope.launch(Dispatchers.IO) {
            var success = false
            var errorMsg = ""
            try {
                if (configuration.isReceiptBluetooth) {
                    val address = configuration.receiptBluetoothAddress
                    if (address.isEmpty()) throw Exception("Bluetooth device not selected")
                    success = BluetoothRawPrinter.print(address, data)
                    if (!success) errorMsg = "Could not send data to Bluetooth printer"
                } else {
                    val connStr = configuration.receiptPrinterConnStr
                    val cleanIp = connStr.removePrefix("TCP:").trim()
                    val parts = cleanIp.split(":")
                    val host = parts[0].trim()
                    val port = if (parts.size > 1) parts[1].toIntOrNull() ?: 9100 else 9100
                    if (host.isEmpty()) throw Exception("IP address is empty")

                    SocketHelper.createBoundSocket(this@SettingsActivity).use { socket ->
                        socket.connect(InetSocketAddress(host, port), 4000)
                        socket.soTimeout = 4000
                        socket.getOutputStream().use { out ->
                            out.write(data)
                            out.flush()
                        }
                    }
                    success = true
                }
            } catch (e: Exception) {
                errorMsg = e.localizedMessage ?: e.message ?: "Print failed"
            }

            withContext(Dispatchers.Main) {
                binding.testReceiptPrintBtn.isEnabled = true
                binding.testReceiptPrintBtn.text = "Test Receipt Print"
                if (success) {
                    Toast.makeText(this@SettingsActivity, "Test receipt printed!", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@SettingsActivity, "Test receipt failed: $errorMsg", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun testKitchenPrint() {
        val inputIp = binding.kitchenIpET.text.toString().trim()
        if (inputIp.isNotEmpty()) {
            configuration.kitchenPrinterIP = inputIp
        }
        val target = configuration.kitchenPrinterTarget
        if (target == Configuration.KITCHEN_TARGET_NONE) {
            Toast.makeText(this, "Kitchen printer is set to None", Toast.LENGTH_SHORT).show()
            return
        }

        binding.testKitchenPrintBtn.isEnabled = false
        binding.testKitchenPrintBtn.text = "Printing..."

        val dummyItems = listOf(
            RegularOrderItem(MenuItem("Pesto Omelette", "PSTO OM", 80f, "Kitchen"), 1, comment = "Well done"),
            RegularOrderItem(MenuItem("Masala Dosa", "DOSA", 50f, "Kitchen"), 1)
        )
        val dummyOrder = Order(469, dummyItems, System.currentTimeMillis(), "09:30")
        val cols = configuration.getColumnsForTarget(target)
        val data = KitchenWriter(listOf(dummyOrder), configuration).writeToEscPos(cols)

        lifecycleScope.launch(Dispatchers.IO) {
            var success = false
            var errorMsg = ""
            try {
                if (configuration.isKitchenBluetooth) {
                    val address = configuration.kitchenBluetoothAddress
                    if (address.isEmpty()) throw Exception("Bluetooth device not selected")
                    success = BluetoothRawPrinter.print(address, data)
                    if (!success) errorMsg = "Could not send data to Bluetooth printer"
                } else {
                    val connStr = configuration.kitchenPrinterConnStr
                    val cleanIp = connStr.removePrefix("TCP:").trim()
                    val parts = cleanIp.split(":")
                    val host = parts[0].trim()
                    val port = if (parts.size > 1) parts[1].toIntOrNull() ?: 9100 else 9100
                    if (host.isEmpty()) throw Exception("IP address is empty")

                    SocketHelper.createBoundSocket(this@SettingsActivity).use { socket ->
                        socket.connect(InetSocketAddress(host, port), 4000)
                        socket.soTimeout = 4000
                        socket.getOutputStream().use { out ->
                            out.write(data)
                            out.flush()
                        }
                    }
                    success = true
                }
            } catch (e: Exception) {
                errorMsg = e.localizedMessage ?: e.message ?: "Print failed"
            }

            withContext(Dispatchers.Main) {
                binding.testKitchenPrintBtn.isEnabled = true
                binding.testKitchenPrintBtn.text = "Test Kitchen Print"
                if (success) {
                    Toast.makeText(this@SettingsActivity, "Test kitchen ticket printed!", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@SettingsActivity, "Test kitchen failed: $errorMsg", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun tryConnect(view: View?) {
        // Handled in MainActivity on mode switch
    }
}
