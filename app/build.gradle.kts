import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// compileSdk pinned to 37; CI can override when an SDK platform isn't yet
// available from Google's public sdkmanager repository.
val compileSdkLevel: Int =
    (project.findProperty("compileSdkOverride") as String?)?.toIntOrNull() ?: 37
val targetSdkLevel: Int =
    (project.findProperty("targetSdkOverride") as String?)?.toIntOrNull() ?: 35

android {
    namespace = "com.codeviewer"
    compileSdk = compileSdkLevel

    defaultConfig {
        applicationId = "com.codeviewer"
        minSdk = 24
        targetSdk = targetSdkLevel
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        viewBinding = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.19.0")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("com.google.android.material:material:1.14.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.2")
    implementation("androidx.activity:activity-ktx:1.13.0")
    implementation("androidx.documentfile:documentfile:1.1.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
}

// When CI forces compileSdk below 37, pin androidx.core to the last 1.17.x
// release (its AAR metadata permits compileSdk 36).
if (compileSdkLevel < 37) {
    configurations.all {
        resolutionStrategy.eachDependency {
            if (requested.group == "androidx.core" &&
                (requested.name == "core" || requested.name == "core-ktx")) {
                useVersion("1.17.0")
                because("androidx.core 1.19.0 requires compileSdk 37, not yet in sdkmanager")
            }
        }
    }
}
