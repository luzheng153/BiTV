# 编译说明

## 环境要求

| 项目 | 版本 | 说明 |
|---|---|---|
| JDK | **11**（11.0.x 实测） | AGP 7.4.2 要求 JDK 11；JDK 17 也能跑，但工程按 11 验证 |
| Gradle | **7.6.4** | 与 AGP 7.4.2 配套；用 Android Studio 自带的也行 |
| Android Gradle Plugin | 7.4.2 | 已在根 `build.gradle` 里声明 |
| Android SDK Platform | **33**（compileSdk） | `build-tools` 用 30.0.3 或更新 |
| minSdk / targetSdk | 23 / 23 | 为了继续支持 Android 6.0 的小米盒子4，**不要提高** |

> 注意：仓库里**没有 gradle wrapper**，用它自带的 `gradlew` 会报错。用本机 Gradle 7.6.4，或直接拿 Android Studio 打开工程（它会用自带的 Gradle）。

## 一、配置 SDK 路径

在工程根目录建 `local.properties`（已被 `.gitignore` 忽略，不会上传）：

```properties
sdk.dir=/你的/Android/Sdk 路径
```

Windows 写法示例：

```properties
sdk.dir=C:/Users/你的用户名/AppData/Local/Android/Sdk
```

## 二、编译

```bash
# 在工程根目录
gradle assembleDebug
```

产物：`app/build/outputs/apk/debug/app-debug.apk`

用 Android Studio：`File → Open` 选工程根目录 → 等 Sync 完成 → `Build → Build Bundle(s)/APK(s) → Build APK(s)`。

## 三、装到盒子

```bash
adb connect <盒子IP>:5555
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

覆盖安装保留登录态；`adb install` 报 `INSTALL_FAILED_UPDATE_INCOMPATIBLE` 说明签名不一致（换过机器或重装过 SDK），只能卸载重装，登录态会丢。

## 四、签名

工程默认用 **debug 签名**，个人自用够了。

想用自己签名：在根目录放 `keystore.properties`（已被 `.gitignore` 忽略）：

```properties
storeFile=keystore/bilitv.jks
storePassword=你的密码
keyAlias=bilitv
keyPassword=你的密码
```

`app/build.gradle` 检测到这个文件存在才会切到 release 签名，不存在就继续用 debug。**Android 6 必须开 v1(JAR) 签名**，工程里已经开了。

## 五、常见问题

**`Could not resolve com.google.android.exoplayer:...`**
离线环境下先在联网机器跑一次依赖下载，或去掉 `--offline`。

**编译报 `Unsupported class file major version`**
JDK 版本不对，换成 JDK 11。

**装到 Android 15+ 的机器上提示不兼容**
预期行为：`targetSdk 23`，Android 15 起要求 ≥24。要用新设备就得抬 `targetSdk`，但会牵动一堆兼容行为，改之前先读交接文档。

**构建很慢 / 内存不足**
根目录 `gradle.properties` 里已设 `org.gradle.jvmargs`，机器内存小就把 `-Xmx` 调低，并加 `--no-daemon --max-workers=1`。