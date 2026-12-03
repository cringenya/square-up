import com.google.protobuf.gradle.id

plugins {
    `java-library`
    alias(libs.plugins.protobuf)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    api(libs.protobuf.java)
    api(libs.grpc.protobuf)
    api(libs.grpc.stub)
    compileOnly(libs.javax.annotation)
}

protobuf {
    protoc { artifact = libs.protobuf.compiler.get().toString() }
    plugins { id("grpc") { artifact = libs.grpc.compiler.get().toString() } }
    generateProtoTasks {
        all().configureEach { plugins { id("grpc") } }
    }
}
