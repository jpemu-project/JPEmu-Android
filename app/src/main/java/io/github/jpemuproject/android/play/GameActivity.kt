// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.play

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.jpemuproject.android.R
import io.github.jpemuproject.android.data.CoreManager
import io.github.jpemuproject.android.data.CrashLog
import io.github.jpemuproject.android.data.GameSystem
import io.github.jpemuproject.android.data.Pad
import io.github.jpemuproject.android.data.RomScanner
import io.github.jpemuproject.android.data.SaveStore
import io.github.jpemuproject.android.data.Systems
import io.github.jpemuproject.android.data.Prefs
import io.github.jpemuproject.android.look.Lang
import io.github.jpemuproject.android.look.Skin
import io.github.jpemuproject.android.look.Skins
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.concurrent.thread

/**
 * 遊ぶ画面（横画面）。別のプロセス（:game）で動き、終わるとプロセスごと閉じる。
 * コアの読み込み → ゲームの読み込み → バッテリーバックアップの読み込み → 描画を始める、の順に進める。
 */
class GameActivity : Activity() {

    companion object {
        private const val EXTRA_SYSTEM = "system"
        private const val EXTRA_URI = "uri"
        private const val EXTRA_NAME = "name"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_SAVE_TREE = "saveTree"

        fun intent(ctx: Context, sys: GameSystem, uri: Uri, name: String, title: String, saveTree: Uri?) =
            Intent(ctx, GameActivity::class.java)
                .putExtra(EXTRA_SYSTEM, sys.id)
                .putExtra(EXTRA_URI, uri.toString())
                .putExtra(EXTRA_NAME, name)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_SAVE_TREE, saveTree?.toString())
    }

    private lateinit var sys: GameSystem
    private lateinit var root: BezelLayout
    private lateinit var skin: Skin
    private var glView: GLSurfaceView? = null
    private var controls: TouchControlsView? = null
    private var loaded = false
    private var menuOpen = false
    private var exiting = false

    private var touchMask = 0
    private var keyMask = 0
    private var axisMask = 0
    // アナログスティック（-1〜1）。画面のスティックとゲームパッドのスティックを足して渡す
    private var touchStickX = 0f
    private var touchStickY = 0f
    private var padLX = 0f
    private var padLY = 0f
    private var padRX = 0f
    private var padRY = 0f

    private lateinit var saves: SaveStore
    private var saveErrorLogged = false
    private var lastSram: ByteArray? = null
    private val handler = Handler(Looper.getMainLooper())
    private val autosave = object : Runnable {
        override fun run() {
            saveSram()
            handler.postDelayed(this, 10_000)
        }
    }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Lang.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            window.attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        sys = Systems.byId(intent.getStringExtra(EXTRA_SYSTEM) ?: "") ?: run { finish(); return }
        val uri = Uri.parse(intent.getStringExtra(EXTRA_URI))
        val name = intent.getStringExtra(EXTRA_NAME) ?: "game"
        val base = RomScanner.safe(name.substringBeforeLast('.'))
        val saveDir = File(filesDir, "saves/${sys.id}").apply { mkdirs() }
        val systemDir = File(filesDir, "system").apply { mkdirs() }
        saves = SaveStore(this, intent.getStringExtra(EXTRA_SAVE_TREE)?.let(Uri::parse), sys, base)

        skin = Skins.byId(Prefs(this).skin)
        root = BezelLayout(this, BezelLayout.aspectOf(sys.id), getString(R.string.play_menu), skin)
        val loading = FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            addView(ProgressBar(context), FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        root.screen = loading
        setContentView(root)

        CrashLog.markPlaying(this, "${sys.id} / ${sys.core} / $name")
        thread(name = "load") {
            val error = try {
                val rom = RomScanner.extractForPlay(this, uri, name, sys, File(cacheDir, "rom"))
                NativeBridge.loadCore(CoreManager.file(this, sys.core).path, systemDir.path, saveDir.path)
                    ?: NativeBridge.loadGame(rom.path)
            } catch (e: Exception) {
                e.message ?: e.toString()
            }
            if (error != null) CrashLog.write(this, "start failed (${sys.id} / ${sys.core} / $name)\n$error")
            if (error == null) {
                val data = try { saves.read("srm") } catch (e: Exception) { CrashLog.write(this, "save read failed\n$e"); null }
                if (data != null) { NativeBridge.setSram(data); lastSram = data }
            }
            runOnUiThread {
                if (error != null) {
                    AlertDialog.Builder(this, dialogTheme())
                        .setTitle(R.string.play_error)
                        .setMessage(error)
                        .setPositiveButton(android.R.string.ok) { _, _ -> exit() }
                        .setOnCancelListener { exit() }
                        .show()
                } else {
                    start()
                }
            }
        }
    }

    private fun start() {
        loaded = true
        val gl = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            // 3D のコアは GL の中身を作り直すのが苦手なので、裏に回っても消さないでおく
            preserveEGLContextOnPause = true
            setRenderer(object : GLSurfaceView.Renderer {
                private var w = 1
                private var h = 1
                override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) = NativeBridge.glInit()
                override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) { w = width; h = height }
                override fun onDrawFrame(gl: GL10?) = NativeBridge.glDraw(w, h)
            })
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        glView = gl
        root.screen = gl
        val c = TouchControlsView(this, sys.pad, skin, { touchMask = it; pushInput() }, { showMenu() }, { x, y -> touchStickX = x; touchStickY = y; pushAnalog() })
        controls = c
        root.controls = c
        handler.postDelayed(autosave, 10_000)
    }

    private fun pushInput() = NativeBridge.setButtons(0, touchMask or keyMask or axisMask)

    private fun pushAnalog() {
        fun v(a: Float) = (a.coerceIn(-1f, 1f) * 32767).toInt()
        NativeBridge.setAnalog(0, 0, v(touchStickX + padLX), v(touchStickY + padLY))
        NativeBridge.setAnalog(0, 1, v(padRX), v(padRY))
    }

    /** 描画のスレッドで実行して、終わるまで待つ */
    private fun <T> onGl(block: () -> T): T? {
        val gl = glView ?: return null
        var result: T? = null
        val latch = CountDownLatch(1)
        gl.queueEvent {
            try { result = block() } finally { latch.countDown() }
        }
        latch.await(3, TimeUnit.SECONDS)
        return result
    }

    // ---------- セーブ ----------

    /** バッテリーバックアップを、変わっていればファイルに書く */
    private fun saveSram() {
        if (!loaded) return
        val data = onGl { NativeBridge.getSram() } ?: return
        if (lastSram?.contentEquals(data) == true) return
        try {
            saves.write("srm", data)
            lastSram = data
        } catch (e: Exception) {
            if (!saveErrorLogged) { saveErrorLogged = true; CrashLog.write(this, "save write failed\n$e"); toast(R.string.play_save_failed) }
        }
    }

    private fun quickSave() {
        val data = onGl { NativeBridge.saveState() }
        if (data == null) { toast(R.string.play_quicksave_failed); return }
        try { saves.write("state", data) } catch (e: Exception) { CrashLog.write(this, "state write failed\n$e"); toast(R.string.play_save_failed); return }
        toast(R.string.play_quicksave_done)
    }

    private fun quickLoad() {
        val data = try { saves.read("state") } catch (_: Exception) { null } ?: run { toast(R.string.play_quickload_none); return }
        val ok = onGl { NativeBridge.loadState(data) } == true
        toast(if (ok) R.string.play_quickload_done else R.string.play_quickload_failed)
    }

    private fun toast(res: Int) = Toast.makeText(this, res, Toast.LENGTH_SHORT).show()

    // ---------- メニュー ----------

    /** メニューの窓の明るさを、スキンに合わせる */
    private fun dialogTheme() =
        if (skin.dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert

    private fun showMenu() {
        if (!loaded || menuOpen) return
        menuOpen = true
        controls?.clear()
        keyMask = 0; axisMask = 0; touchMask = 0
        pushInput()
        touchStickX = 0f; touchStickY = 0f; padLX = 0f; padLY = 0f; padRX = 0f; padRY = 0f
        pushAnalog()
        onGl { NativeBridge.setPaused(true) }
        val items = arrayOf(
            getString(R.string.play_resume),
            getString(R.string.play_quicksave),
            getString(R.string.play_quickload),
            getString(R.string.play_reset),
            getString(R.string.play_exit),
        )
        AlertDialog.Builder(this, dialogTheme())
            .setTitle(intent.getStringExtra(EXTRA_TITLE))
            .setItems(items) { _, which ->
                when (which) {
                    1 -> quickSave()
                    2 -> quickLoad()
                    3 -> onGl { NativeBridge.reset() }
                    4 -> { exit(); return@setItems }
                }
            }
            .setOnDismissListener {
                menuOpen = false
                if (!exiting) onGl { NativeBridge.setPaused(false) }
            }
            .show()
    }

    private fun exit() {
        if (exiting) return
        exiting = true
        handler.removeCallbacks(autosave)
        if (loaded) {
            saveSram()
            onGl { NativeBridge.unload() }
        }
        CrashLog.clearPlaying(this)
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (loaded) showMenu() else exit()
    }

    override fun onPause() {
        super.onPause()
        if (loaded && !exiting) {
            saveSram()
            onGl { NativeBridge.setPaused(true) }
        }
        glView?.onPause()
    }

    override fun onResume() {
        super.onResume()
        glView?.onResume()
        if (loaded && !menuOpen && !exiting) onGl { NativeBridge.setPaused(false) }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(autosave)
        // コアは読み込み直せないことがあるので、遊ぶ画面のプロセスごと閉じる
        if (isFinishing) Process.killProcess(Process.myPid())
    }

    // ---------- ゲームパッド ----------

    private fun padButton(keyCode: Int): Int? = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP -> Pad.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> Pad.DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> Pad.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> Pad.RIGHT
        // 下のボタンが B、右のボタンが A（スーパーファミコンと同じ並び）
        KeyEvent.KEYCODE_BUTTON_A -> Pad.B
        KeyEvent.KEYCODE_BUTTON_B -> Pad.A
        KeyEvent.KEYCODE_BUTTON_X -> Pad.Y
        KeyEvent.KEYCODE_BUTTON_Y -> Pad.X
        KeyEvent.KEYCODE_BUTTON_L1 -> Pad.L
        KeyEvent.KEYCODE_BUTTON_R1 -> Pad.R
        KeyEvent.KEYCODE_BUTTON_L2 -> 12
        KeyEvent.KEYCODE_BUTTON_R2 -> 13
        KeyEvent.KEYCODE_BUTTON_THUMBL -> 14
        KeyEvent.KEYCODE_BUTTON_THUMBR -> 15
        KeyEvent.KEYCODE_BUTTON_START -> Pad.START
        KeyEvent.KEYCODE_BUTTON_SELECT -> Pad.SELECT
        else -> null
    }

    private fun fromPad(e: android.view.InputEvent): Boolean {
        val s = e.source
        return s and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
            s and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK ||
            s and InputDevice.SOURCE_DPAD == InputDevice.SOURCE_DPAD
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (loaded && !menuOpen) {
            if (event.keyCode == KeyEvent.KEYCODE_BUTTON_MODE) {
                if (event.action == KeyEvent.ACTION_UP) showMenu()
                return true
            }
            val b = padButton(event.keyCode)
            if (b != null && fromPad(event)) {
                keyMask = if (event.action == KeyEvent.ACTION_DOWN) keyMask or (1 shl b) else keyMask and (1 shl b).inv()
                pushInput()
                // ゲームパッドで遊んでいる間は、画面のボタンを隠す
                controls?.visibility = View.GONE
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (loaded && !menuOpen && fromPad(event) && event.action == MotionEvent.ACTION_MOVE) {
            val hx = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hy = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
            val x = event.getAxisValue(MotionEvent.AXIS_X)
            val y = event.getAxisValue(MotionEvent.AXIS_Y)
            // アナログスティックのある機種（N64）は、スティックをそのまま渡す。ない機種は十字キーの代わりにする
            val analog = sys.pad.stick
            var m = 0
            if (hx < -0.5f || (!analog && x < -0.5f)) m = m or (1 shl Pad.LEFT)
            if (hx > 0.5f || (!analog && x > 0.5f)) m = m or (1 shl Pad.RIGHT)
            if (hy < -0.5f || (!analog && y < -0.5f)) m = m or (1 shl Pad.UP)
            if (hy > 0.5f || (!analog && y > 0.5f)) m = m or (1 shl Pad.DOWN)
            // L2・R2 が軸（アナログのトリガー）のゲームパッド
            if (maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE)) > 0.5f) m = m or (1 shl Pad.Z)
            if (maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS)) > 0.5f) m = m or (1 shl 13)
            if (m != axisMask) {
                axisMask = m
                pushInput()
                if (m != 0) controls?.visibility = View.GONE
            }
            if (analog) {
                val rx = event.getAxisValue(MotionEvent.AXIS_Z)
                val ry = event.getAxisValue(MotionEvent.AXIS_RZ)
                if (x != padLX || y != padLY || rx != padRX || ry != padRY) {
                    padLX = x; padLY = y; padRX = rx; padRY = ry
                    pushAnalog()
                    if (maxOf(kotlin.math.abs(x), kotlin.math.abs(y), kotlin.math.abs(rx), kotlin.math.abs(ry)) > 0.5f) controls?.visibility = View.GONE
                }
            }
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        // 画面にさわったら、画面のボタンをまた出す
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && controls?.visibility == View.GONE) controls?.visibility = View.VISIBLE
        return super.dispatchTouchEvent(ev)
    }
}
