// Top-level build file
buildscript {
	repositories {
		google()
		mavenCentral()
		maven { url = uri("https://maven.mappls.com/repository/mappls/") }
	}
	dependencies {
		classpath("com.mappls.services:mappls-services:1.0.0")
	}
}

plugins {
	id("com.android.application") version "9.5.3" apply false
	kotlin("android") version "2.2.10" apply false
}

ext {
	set("android.useAndroidX", true)
	set("android.enableJetifier", true)
}

tasks.register("clean", Delete::class) {
	delete(rootProject.buildDir)
}
