plugins {
	id("com.android.application")
	kotlin("android")
	id("kotlin-kapt")
	id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
	id("com.mappls.services.android")
}

android {
	namespace = "com.lucy.voiceagent"
	compileSdk = 36

	defaultConfig {
		applicationId = "com.lucy.voiceagent"
		minSdk = 28
		targetSdk = 36
		versionCode = 1
		versionName = "1.0.0"

		testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
	}

	buildTypes {
		release {
			isMinifyEnabled = false
			proguardFiles(
				getDefaultProguardFile("proguard-android-optimize.txt"),
				"proguard-rules.pro"
			)
		}
	}

	compileOptions {
		sourceCompatibility = JavaVersion.VERSION_11
		targetCompatibility = JavaVersion.VERSION_11
	}

	kotlinOptions {
		jvmTarget = "11"
		freeCompilerArgs += listOf("-Xskip-metadata-version-check")
	}

	buildFeatures {
		aidl = true
		buildConfig = true
		compose = true
	}

	composeOptions {
		kotlinCompilerExtensionVersion = "1.5.8"
	}
}

dependencies {
	// Jetpack Composeff
	val composeBom = platform("androidx.compose:compose-bom:2024.02.00")
	implementation(composeBom)
	implementation("androidx.compose.ui:ui")
	implementation("androidx.compose.ui:ui-graphics")
	implementation("androidx.compose.ui:ui-tooling-preview")
	implementation("androidx.compose.material3:material3")
	implementation("androidx.compose.animation:animation")
	implementation("androidx.compose.foundation:foundation")
	implementation("androidx.compose.runtime:runtime")
	implementation("androidx.activity:activity-compose:1.8.2")
	implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.7.0")

	// Mappls Vector Maps SDK
	implementation("com.mappls.sdk:mappls-android-sdk:9.0.4")

	// AndroidX & Core
	implementation("androidx.core:core-ktx:1.12.0")
	implementation("androidx.appcompat:appcompat:1.6.1")
	implementation("com.google.android.material:material:1.10.0")
	implementation("androidx.constraintlayout:constraintlayout:2.1.4")
	implementation("androidx.cardview:cardview:1.0.0")

	// Kotlin & Coroutines
	implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
	implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")

	// Google Generative AI (Gemini 1.5 Flash)
	implementation("com.google.ai.client.generativeai:generativeai:0.7.0")

	// Gson
	implementation("com.google.code.gson:gson:2.10.1")

	// OkHttp
	implementation("com.squareup.okhttp3:okhttp:4.12.0")
	implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")

	// Retrofit
	implementation("com.squareup.retrofit2:retrofit:2.9.0")
	implementation("com.squareup.retrofit2:converter-gson:2.9.0")

	// Androidx Work & Lifecycle
	implementation("androidx.work:work-runtime-ktx:2.8.1")
	implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.6.2")
	implementation("androidx.lifecycle:lifecycle-process:2.6.2")

	// Logging
	implementation("com.jakewharton.timber:timber:5.0.1")

	// Vosk Offline Speech Recognition
	implementation("com.alphacephei:vosk-android:0.3.75")

	// Testing
	testImplementation("junit:junit:4.13.2")
	androidTestImplementation("androidx.test.ext:junit:1.1.5")
	androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
}
