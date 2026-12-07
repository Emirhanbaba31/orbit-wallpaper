# Orbit

**Orbit**, minimal ve hafif bir video duvar kağıdı uygulamasıdır — Windows ve Android için.

Siyah-beyaz uzay arayüzü, gereksiz arka plan servisi olmadan GPU hızlandırmalı video oynatma ve görünürlük tabanlı akıllı duraklatma sunar.

## Özellikler

- **Video duvar kağıdı:** MP4, MKV, WebM, MOV, M4V videolarını ekrana tam sığacak şekilde (`crop-to-fill`) kesintisiz döngüde oynatır.
- **Akıllı duraklatma:** Windows'ta masaüstü başka bir pencereyle kaplandığında, Android'de ana ekran görünürlüğünü kaybettiğinde oynatmayı otomatik durdurur.
- **Ses kontrolü:** Varsayılan olarak sessiz başlar; isteğe bağlı ses açma ve yüzde cinsinden ses düzeyi ayarı sunar.
- **Önizleme & meta bilgi:** Seçilen videonun kare önizlemesi, dosya adı, çözünürlüğü ve süresi.
- **Sıfır şişkinlik:** Windows sürümü tek dosya (`Orbit.exe`, yalnızca yerleşik .NET Framework 4.x ile derlenir); Android sürümü saf Kotlin + Android Views + Media3 ExoPlayer kullanır.

## Klasör Yapısı

```text
.
├─ windows/                 # Windows sürümü (WPF + WorkerW + Media Foundation)
│  ├─ build.cmd             # SDK gerektirmeden yerleşik csc.exe ile derler
│  └─ src/
│     ├─ Orbit.cs
│     ├─ Ui.xaml
│     ├─ app.manifest
│     └─ orbit.ico
├─ android/                 # Android Live Wallpaper sürümü (Kotlin + Media3 ExoPlayer)
│  ├─ app/
│  ├─ gradle/
│  └─ gradlew
└─ .github/workflows/
   └─ build.yml             # Windows .exe ve Android .apk otomatik derleme
```

## Derleme

### Windows

Windows'ta ek bir SDK kurulumu gerekmez:

```cmd
windows\build.cmd
```

Çıktı: `windows\Orbit.exe` (doğrulama için `windows\Orbit.exe --selftest`).

### Android

JDK 21 ve Android SDK (API 36) gerekir:

```bash
cd android
./gradlew assembleDebug
```

Çıktı: `android/app/build/outputs/apk/debug/app-debug.apk`

Cihaza kurulum:

```bash
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
```
