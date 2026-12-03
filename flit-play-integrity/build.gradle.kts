plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("maven-publish")
}

version = project(":flit").version
group = "com.agentflit"

android {
    namespace = "com.agentflit.sdk.playintegrity"
    compileSdk = 34

    defaultConfig {
        // Google's Play Integrity library needs Android 6.
        minSdk = 23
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
    // Part of this library's API: an app using it gets Play Integrity with it.
    api("com.google.android.play:integrity:1.6.0")
}

afterEvaluate {
    publishing {
        publications {
            create<MavenPublication>("release") {
                from(components["release"])
                artifactId = "flit-play-integrity"
                pom {
                    name.set("Flit for Android: Play Integrity")
                    description.set("Play Integrity tokens for Flit's Android SDK.")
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
