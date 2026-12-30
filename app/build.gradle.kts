import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.toque"
    compileSdk = 34

    defaultConfig {
        applicationId = "app.toque"
        minSdk = 23          // Android 6.0, celui du Monsieur Cuisine Connect
        targetSdk = 28
        // Pour publier une mise à jour : augmenter les deux valeurs puis pousser sur GitHub
        // (la version est publiée automatiquement, voir .github/workflows/release.yml).
        versionCode = 20
        versionName = "1.8.0"
    }

    signingConfigs {
        // Clé du projet, publique exprès : toutes les compilations (PC, GitHub) portent la même
        // signature, donc chaque mise à jour s'installe par-dessus la précédente.
        create("toque") {
            storeFile = file("signature/toque.p12")
            storeType = "PKCS12"
            storePassword = "toque-public"
            keyAlias = "toque"
            keyPassword = "toque-public"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("toque")
        }
        release {
            // R8 non activé tant qu'il n'a pas été essayé sur un robot (Android 6). Essai sans rien modifier :
            // gradlew :app:assembleRelease -Pbae.r8=true (APK à ne pas diffuser avant l'essai)
            isMinifyEnabled = project.findProperty("bae.r8") == "true"
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("toque")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    sourceSets["main"].java.srcDirs("src/main/kotlin")
    // bae-root.sh et adbd-veilleur.sh (tools/robot) embarqués : l'appli les remet à jour sur le robot (une mise à jour depuis les réglages suffit)
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/robotAssets"))

    lint {
        // le robot est en Android 6 : un appel trop récent le fait planter, donc c'est une erreur bloquante
        abortOnError = true
        fatal += "NewApi"
        checkDependencies = true
        checkReleaseBuilds = false
        disable += setOf("ExpiredTargetSdkVersion", "OldTargetApi")
    }
}

val copyRobotScripts = tasks.register<Copy>("copyRobotScripts") {
    from(rootProject.file("tools/robot/bae-root.sh"), rootProject.file("tools/robot/adbd-veilleur.sh"))
    into(layout.buildDirectory.dir("generated/robotAssets/robot"))
}
tasks.named("preBuild") { dependsOn(copyRobotScripts) }

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
}

dependencies {
    implementation(project(":core"))
    // même JUnit que core (déjà en cache) : tests JVM du serveur web (app.toque.web)
    testImplementation("junit:junit:4.13.2")
}
