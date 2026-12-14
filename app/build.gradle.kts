plugins {
    id("com.android.application") version "9.3.3"
}

dependencies {
    implementation("com.google.mediapipe:tasks-vision:0.10.32")
    implementation("androidx.activity:activity:1.8.0")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-video:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
}

android {
    namespace = "com.squatformcoach"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.squatformcoach"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
