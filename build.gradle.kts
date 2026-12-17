plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
    // 画面写真をパソコンで撮る道具（テストのときだけ使う。アプリには入らない）
    id("app.cash.paparazzi") version "1.3.5" apply false
}
