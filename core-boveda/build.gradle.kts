import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Bóveda anti-robo: cripto (HMAC, HKDF, AES-GCM, scrypt), Shamir 2-de-3, FastCDC, Merkle, formato, plan de respaldo y
// protocolo de sellado. Kotlin puro + JCA, sin Android (listo para KMP).
plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}
