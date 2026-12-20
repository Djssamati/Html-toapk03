plugins {
    id("com.android.application")
}

android {
    namespace = "com.htmlapk.template"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.htmlapk.template"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        // قيم نائبة: يستبدلها المحوّل داخل ملف AndroidManifest أثناء البناء
        versionName = "__VERSION_NAME__"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}
