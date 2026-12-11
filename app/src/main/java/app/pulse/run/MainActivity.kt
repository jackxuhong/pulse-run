package app.pulse.run

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.Toast
import app.pulse.run.core.Route
import app.pulse.run.ui.Host
import app.pulse.run.ui.PulseView
import java.io.File

class MainActivity : Activity(), Host {
    private lateinit var engine: Engine
    private lateinit var view: PulseView
    private var afterPermission: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        engine = Engine(applicationContext)
        view = PulseView(this, engine, this)
        setContentView(view)
        hideBars()
        engine.startServices()
    }

    override fun onResume() { super.onResume(); hideBars(); view.invalidate() }

    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) hideBars() }

    override fun onDestroy() {
        engine.stopServices()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() { if (!view.onBackPressed()) super.onBackPressed() }

    @Suppress("DEPRECATION")
    private fun hideBars() {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
    }

    // ---- Host

    override fun askText(title: String, initial: String, numeric: Boolean, done: (String) -> Unit) {
        val input = EditText(this)
        input.setText(initial)
        input.setSelectAllOnFocus(true)
        input.inputType = if (numeric) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL else InputType.TYPE_CLASS_TEXT
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(title)
            .setView(input)
            .setPositiveButton("OK") { _, _ -> done(input.text.toString()); view.invalidate() }
            .setNegativeButton("Cancel", null)
            .show()
            .also { input.requestFocus() }
    }

    override fun choose(title: String, items: List<String>, done: (Int) -> Unit) {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(title)
            .setItems(items.toTypedArray()) { _, i -> done(i); view.invalidate() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun confirm(title: String, message: String, yes: String, done: () -> Unit) {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(yes) { _, _ -> done(); view.invalidate() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun pickGpx() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        try { startActivityForResult(i, REQ_GPX) } catch (e: Exception) { Toast.makeText(this, "No file picker on this device", Toast.LENGTH_LONG).show() }
    }

    @Deprecated("Activity result API is not in the platform on Android 7")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_GPX || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return
            val name = (uri.lastPathSegment ?: "route").substringAfterLast('/').substringAfterLast(':').substringBeforeLast('.')
                .replace(Regex("[^A-Za-z0-9 ._-]"), "_").take(60).ifBlank { "route" }
            Route.fromGpx(bytes.inputStream(), name)  // check it before keeping it
            File(engine.routesDir, "$name.gpx").writeBytes(bytes)
            Toast.makeText(this, "Route added", Toast.LENGTH_SHORT).show()
            view.current.onShow()
            view.invalidate()
        } catch (e: Exception) {
            Toast.makeText(this, "That file has no route with elevations", Toast.LENGTH_LONG).show()
        }
    }

    override fun ensureBluetoothScanPermission(then: () -> Unit) {
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) { then(); return }
        afterPermission = then
        requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION), REQ_BT)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_BT && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) afterPermission?.invoke()
        afterPermission = null
        view.invalidate()
    }

    companion object {
        private const val REQ_GPX = 41
        private const val REQ_BT = 42
    }
}
