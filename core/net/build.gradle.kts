// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Pourya FA
// :core:net — Scrollback's network core as a library (0.17 plan, step 1): redirect-safe HTTP,
// Test connection with plain-language errors, alternate address fallback and the Android 17
// local network permission. No dependency on the app, its database or its screens.
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.scrollback.core.net"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        minSdk = 33
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = false
    }
}

dependencies {
    // OkHttpClient, Request and Interceptor are part of this module's public API.
    api(libs.okhttp)
    // LocalNetwork exposes a StateFlow.
    api(libs.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
}
