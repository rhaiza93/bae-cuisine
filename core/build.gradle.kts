import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Logique pure (protocole, sécurité, pilotage, recettes, recherche) : testable sans Android.
plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    // I18nTest et WebI18nTest lisent les sources de app/ : les déclarer pour que Gradle relance le test quand elles changent.
    inputs.dir("../app/src/main/kotlin").withPropertyName("appKotlin").optional()
    inputs.dir("../app/src/main/assets/lang").withPropertyName("appLang").optional()
    inputs.dir("../app/src/main/assets/web").withPropertyName("appWeb").optional()
    // TwinIntegrationTest s'exécute seulement si tools/twin.py tourne (sinon ignoré).
    testLogging { events("passed", "skipped", "failed") }
}

// Outil de développement : export des recettes officielles pour le robot simulé (tools/web-dev).
tasks.register<JavaExec>("exportLidl") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("app.toque.core.tools.ExportLidlKt")
    args = listOfNotNull(project.findProperty("out")?.toString() ?: "lidl.json", project.findProperty("device")?.toString(), project.findProperty("skip")?.toString())
}
