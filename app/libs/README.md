# Samsung Health Data SDK

Place `samsung-health-data-1.1.0.aar` in this directory.

Download from the Samsung Health Developer portal:
https://developer.samsung.com/health/android/data/api-reference.html

The app/build.gradle.kts already picks up all *.aar files in this folder via:
  implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar", "*.jar"))))
