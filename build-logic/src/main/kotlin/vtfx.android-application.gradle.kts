/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// Conventions for the sample app, which uses Jetpack Compose.

import org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        // The same as the library (vtfx.android-library).
        minSdk = 29
        targetSdk = 37
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        allWarningsAsErrors.set(true)
        // Results must be used, as the CheckReturnValue checks of other build systems require
        // (docs/decisions/0088). Only a check: the sources compile without it.
        freeCompilerArgs.add("-Xreturn-value-checker=full")
        // The sources also compile with Kotlin 2.0, for builds of them with an older compiler
        // (docs/decisions/0098). The last flag silences the warning that 2.0 is deprecated.
        languageVersion.set(KotlinVersion.KOTLIN_2_0)
        apiVersion.set(KotlinVersion.KOTLIN_2_0)
        freeCompilerArgs.add("-Xsuppress-version-warnings")
        // Language version 2.0 would also bring back the JVM default methods mode of Kotlin 2.0,
        // which changes the ABI of interfaces with default bodies (docs/decisions/0087 topic 5).
        jvmDefault.set(JvmDefaultMode.ENABLE)
    }
}
