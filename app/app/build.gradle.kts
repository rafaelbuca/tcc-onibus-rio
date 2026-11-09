plugins {
    id("com.android.application")
}

android {
    namespace = "br.uva.tcconibus"
    compileSdk = 35

    defaultConfig {
        applicationId = "br.uva.tcconibus"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Alinha as versões da biblioteca padrão do Kotlin trazidas indiretamente
    // pelas dependências; sem isso o build falha com "Duplicate class kotlin..."
    implementation(platform("org.jetbrains.kotlin:kotlin-bom:1.8.22"))
    implementation("androidx.appcompat:appcompat:1.7.0")
    // Componentes do Material Design (cartões, chips, botões segmentados)
    implementation("com.google.android.material:material:1.12.0")
    // Mapa com OpenStreetMap
    implementation("org.osmdroid:osmdroid-android:6.1.20")
}
