// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.play

/**
 * C++ の部品（bridge.cpp）の呼び口。
 * loadCore / loadGame のあとは、すべて描画のスレッド（GLSurfaceView の queueEvent）から呼ぶ。
 */
object NativeBridge {
    init {
        System.loadLibrary("jpemu_bridge")
    }

    /** コアを読み込む。うまくいけば null、だめならその理由 */
    @JvmStatic external fun loadCore(corePath: String, systemDir: String, saveDir: String): String?
    @JvmStatic external fun setVariable(key: String, value: String)
    /** ゲームを読み込む。うまくいけば null、だめならその理由 */
    @JvmStatic external fun loadGame(romPath: String): String?
    @JvmStatic external fun coreName(): String?
    @JvmStatic external fun glInit()
    @JvmStatic external fun glDraw(width: Int, height: Int)
    @JvmStatic external fun setButtons(port: Int, mask: Int)
    /** アナログスティック。stick は 0 が左、1 が右。x, y は -32767〜32767（右・下がプラス） */
    @JvmStatic external fun setAnalog(port: Int, stick: Int, x: Int, y: Int)
    @JvmStatic external fun setPaused(paused: Boolean)
    @JvmStatic external fun getSram(): ByteArray?
    @JvmStatic external fun setSram(data: ByteArray): Boolean
    @JvmStatic external fun saveState(): ByteArray?
    @JvmStatic external fun loadState(data: ByteArray): Boolean
    @JvmStatic external fun reset()
    @JvmStatic external fun unload()
}
