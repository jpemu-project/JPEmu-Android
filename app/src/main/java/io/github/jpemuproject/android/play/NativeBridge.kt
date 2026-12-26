// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.play

/**
 * C++ の部品（bridge.cpp）の呼び口。
 * loadCore / loadGame のあとは、すべて描画のスレッド（GLSurfaceView の queueEvent）から呼ぶ。
 */
object NativeBridge {
    const val SRAM = 0             // バッテリーバックアップ
    const val RTC = 1              // カートリッジの時計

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
    /** 1回分を描く。ゲームの絵を映したら true（まだ1コマも出ていなければ false） */
    @JvmStatic external fun glDraw(width: Int, height: Int): Boolean
    @JvmStatic external fun setButtons(port: Int, mask: Int)
    /** アナログスティック。stick は 0 が左、1 が右。x, y は -32767〜32767（右・下がプラス） */
    @JvmStatic external fun setAnalog(port: Int, stick: Int, x: Int, y: Int)
    /** 画面へのタッチ。x, y はゲームの画面の中での位置（-1〜1、右・下がプラス） */
    @JvmStatic external fun setPointer(x: Float, y: Float, down: Boolean)
    /** つなぐコントローラーの種類（loadGame の前に呼ぶ） */
    @JvmStatic external fun setPadDevice(device: Int)
    /** 2人目からのコントローラーを、使い始めたときにつなぐ（loadGame のあとに呼ぶ） */
    @JvmStatic external fun plugPad(port: Int)
    /** 別のディスクに入れ替える */
    @JvmStatic external fun insertDisc(path: String): Boolean
    /** 音に掛ける値（0〜1）。1 ならコアの音のまま */
    @JvmStatic external fun setVolume(gain: Float)
    @JvmStatic external fun setPaused(paused: Boolean)
    /** セーブにあたるメモリーの中身。id は SRAM か RTC。無ければ null */
    @JvmStatic external fun getMemory(id: Int): ByteArray?
    @JvmStatic external fun setMemory(id: Int, data: ByteArray): Boolean
    /** クイックセーブをファイルに書く。0：コアが対応していない、1：できた、2：書けない */
    @JvmStatic external fun saveState(path: String): Int
    @JvmStatic external fun loadState(path: String): Boolean
    @JvmStatic external fun reset()
    /** ボタンを順に押す（masks[i] を frames[i] コマの間）。前の分が終わっていなければ false */
    @JvmStatic external fun press(masks: IntArray, frames: IntArray): Boolean
    /** press のあとに、コアが最後に出した知らせ（英語） */
    @JvmStatic external fun message(): String
    /** チートコードを、渡したものだけにする */
    @JvmStatic external fun setCheats(codes: Array<String>)
    @JvmStatic external fun unload()
}
