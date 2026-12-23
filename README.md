# legacy-lwjgl3

A hacky over-engineered project that runs LWJGL3 for Minecraft b1.7.3,
allowing you to use modern LWJGL features and libraries on older Minecraft versions.

### Table of Contents
 * [Usage](#usage)
   * [Dev Environments](#dev-environments)
 * [Performance Increases?](#performance-increases) 
 * [Contributing](#contributing)

## Credits
A whole lot of this code is just code from the original LWJGL2 project modified to work with LWJGL3.

Thanks to gudenau for the original <https://github.com/gudenau/MC-LWJGL3>, a big portion of this code is from that project.

Further changes are based on yet another fork: <https://github.com/Lassebq/legacy-lwjgl3>

# Usage
Needs Java 25 or newer.

## Dev Environments
Pick a version from the [releases](https://github.com/Adventurecraft-Awakening/AC-LWJGL3-Injector/releases),
then add this to your `build.gradle`, replacing `%VERSION%` with it. Versions before 0.3.0-rc1 are not available this way.
```groovy
import org.gradle.internal.os.OperatingSystem

def lwjglVersion = "3.4.3"
def os = OperatingSystem.current()
def lwjglNatives = "natives-" + (os.isWindows() ? "windows" : os.isMacOsX() ? "macos" : "linux")
if (System.getProperty("os.arch") == "aarch64") {
    lwjglNatives += "-arm64"
}

repositories {
    mavenCentral()

    // The injector is published as GitHub release assets, laid out as an Ivy repository.
    exclusiveContent {
        forRepository {
            ivy {
                url = "https://github.com/Adventurecraft-Awakening/AC-LWJGL3-Injector/releases/download"
                patternLayout {
                    artifact "[revision]/[module]-[revision](-[classifier]).[ext]"
                    ivy "[revision]/ivy-[revision].xml"
                }
                metadataSources { ivyDescriptor() }
            }
        }
        filter { includeModule "com.github.Adventurecraft-Awakening", "AC-LWJGL3-Injector" }
    }
}

dependencies {
    // Brings in the LWJGL modules it uses; their natives depend on your platform.
    implementation "com.github.Adventurecraft-Awakening:AC-LWJGL3-Injector:%VERSION%"

    runtimeOnly "org.lwjgl:lwjgl:$lwjglVersion:$lwjglNatives"
    runtimeOnly "org.lwjgl:lwjgl-sdl:$lwjglVersion:$lwjglNatives"
    runtimeOnly "org.lwjgl:lwjgl-openal:$lwjglVersion:$lwjglNatives"
    runtimeOnly "org.lwjgl:lwjgl-opengl:$lwjglVersion:$lwjglNatives"
}

configurations.all {
    // Removes LWJGL2 dependencies
    exclude group: "org.lwjgl.lwjgl"
}
```

## Clients
The jar attached to each release goes on the classpath in place of LWJGL2, next to the LWJGL 3 jars and natives listed
above. It is not a mod, so it does not belong in the mods folder.

# Performance Increases?
While increasing performance was not the main point you do very much do see a benefit from LWJGl3's quite substantial performance increase,
resulting in a bump of about 20 fps (for me) even while having to emulate a lot of LWJGL2 code that got removed.

![results](.github/results.png) <br>
The settings used
```yaml
JDK: temurin-17 (Adopt OpenJDK Hotspot 17)
JVM Options:
  -client
  -server
mods:
  - fabricloader 0.13.3,
  - java 17,
  - minecraft 1.8.9
World seed: 123
Options changed from default:
  - Map FPS: unlimited
  - Use VBOS: true
  - VSync: Disabled
```

# Contributing
This project is a work in progress, if you have any suggestions or want to contribute feel free to open an issue or pull
request.
