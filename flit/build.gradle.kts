plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("maven-publish")
}

// One number, here. A release is this value and a git tag of the same name.
version = "0.3.0"
group = "com.agentflit"

android {
    namespace = "com.agentflit.sdk"
    compileSdk = 34

    defaultConfig {
        minSdk = 21
        consumerProguardFiles("consumer-rules.pro")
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
    // None at run time: the SDK uses what Android already has.
    testImplementation("junit:junit:4.13.2")
    // Android's own org.json is a stub off a device; the tests need a real one.
    testImplementation("org.json:json:20240303")
}

// What an app's build downloads. The release component only exists once the
// Android plugin has configured the variant, hence afterEvaluate.
afterEvaluate {
    publishing {
        publications {
            create<MavenPublication>("release") {
                from(components["release"])
                artifactId = "flit"
                pom {
                    name.set("Flit for Android")
                    description.set("Collects what an app can say about its device and exchanges it for a Flit visit token.")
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
