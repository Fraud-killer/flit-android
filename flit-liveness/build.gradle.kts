plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("maven-publish")
}

version = project(":flit").version
group = "com.agentflit"

android {
    namespace = "com.agentflit.sdk.liveness"
    compileSdk = 34

    defaultConfig {
        minSdk = 21
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    publishing {
        singleVariant("release") {
            withSourcesJar()
        }
    }

    sourceSets {
        getByName("main").java.srcDirs("src/main/kotlin")
    }
}

dependencies {
    api(project(":flit"))
    // CameraX: the front camera on Android 5 and later. 1.3 is the last line
    // that builds against Android 14 (compileSdk 34), as the rest of the SDK does.
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    api("androidx.camera:camera-view:1.3.4")
}

afterEvaluate {
    publishing {
        publications {
            create<MavenPublication>("release") {
                from(components["release"])
                artifactId = "flit-liveness"
                pom {
                    name.set("Flit for Android: liveness camera")
                    description.set("The front camera for Flit's built-in liveness check, on CameraX.")
                    url.set("https://github.com/Fraud-killer/flit-android")
                    licenses {
                        license {
                            name.set("MIT License")
                            url.set("https://opensource.org/licenses/MIT")
                        }
                    }
                }
            }
        }
    }
}
