plugins {
    id("com.android.application") version "8.13.1" apply false
    id("org.jetbrains.kotlin.android") version "2.2.21" apply false
}

// 产物默认落在工程内 build/；本地想挪到别处，可在（用户级）gradle.properties 配：
//   whale.buildDir=../whale-build   （相对工程根，或写本机任意绝对路径）
providers.gradleProperty("whale.buildDir").orNull?.let {
    layout.buildDirectory.set(file("$it/root"))
}
