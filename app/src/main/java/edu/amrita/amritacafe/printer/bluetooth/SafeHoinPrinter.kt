package edu.amrita.amritacafe.printer.bluetooth

import android.content.Context
import android.util.Log
import com.example.hoinprinterlib.HoinPrinter
import com.example.hoinprinterlib.module.PrinterCallback
import java.lang.reflect.Modifier

/**
 * The Hoin SDK keeps one printer object and shuts the old connection down whenever it is fetched again,
 * e.g. when the screen rotates. That shutdown throws if Bluetooth never gave it a socket, which crashed
 * the app 16 times on 80119. The connection is already closed at that point, so start with a new object.
 */
object SafeHoinPrinter {
    private const val TAG = "SafeHoinPrinter"

    fun get(context: Context, callback: PrinterCallback): HoinPrinter =
        try {
            HoinPrinter.getInstance(context, 1, callback)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Printer SDK failed to restart, creating a new one: $e")
            forgetInstance()
            HoinPrinter.getInstance(context, 1, callback)
        }

    fun destroy(printer: HoinPrinter) {
        try {
            printer.destroy()
        } catch (e: RuntimeException) {
            Log.w(TAG, "Printer SDK failed to shut down: $e")
            forgetInstance()
        }
    }

    // Found by type, not by name, so it also works if the release build renames fields.
    private fun forgetInstance() {
        HoinPrinter::class.java.declaredFields
            .filter { Modifier.isStatic(it.modifiers) && it.type == HoinPrinter::class.java }
            .forEach { it.isAccessible = true; it.set(null, null) }
    }
}
