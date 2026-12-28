plugins {
    id("com.android.application") version "8.13.1" apply false
    id("org.jetbrains.kotlin.android") version "2.2.21" apply false
}

// 产物默认落在工程内 build/；本地想挪到别处，在用户级 gradle.properties 配：
//   whale.buildDir=D:/WhaleAgentBuild
providers.gradleProperty("whale.buildDir").orNull?.let {
    layout.buildDirectory.set(file("$it/root"))
}
