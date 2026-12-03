plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("maven-publish")
}

version = project(":flit").version
group = "com.agentflit"

android {
    namespace = "com.agentflit.sdk.passkeys"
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
        getByName("test").java.srcDirs("src/test/kotlin")
    }
}

dependencies {
    api(project(":flit"))
    // Google's Credential Manager: passkeys on Android 9 and later, through
    // Google Play services below Android 14.
    api("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")

    testImplementation("junit:junit:4.13.2")
    // Android's own org.json is a stub off a device; the tests need a real one.
    testImplementation("org.json:json:20240303")
}

afterEvaluate {
    publishing {
        publications {
            create<MavenPublication>("release") {
                from(components["release"])
                artifactId = "flit-passkeys"
                pom {
                    name.set("Flit for Android: passkeys")
                    description.set("Passkey registration and step-ups for Flit, on Credential Manager.")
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
