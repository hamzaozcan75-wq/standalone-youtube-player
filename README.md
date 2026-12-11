# Simple YouTube Player (Galaxy A3 uyumlu)

IPTV özelliklerinden arındırılmış, tek işi YouTube oynatmak olan bağımsız Android uygulaması.

## Özellikler

- Gerçek YouTube mobil arayüzü (`m.youtube.com`) WebView içinde: arama, ana sayfa, öneriler
- **Ses / dublaj seçimi:** web oynatıcı çoklu ses sunarsa anında değiştirir; sunmazsa
  Innertube üzerinden dublaj parçaları çözülüp video + ses senkron çalışan yerel oynatıcı açılır
- Yerel oynatıcıda: oynat/duraklat, ±10 sn, zaman çubuğu, tam ekran, PiP (Android 8+)
- **Küçük oynatıcı (PiP):** üst çubuktaki `PiP` düğmesi videoyu sağ alta küçültür;
  aşağı kaydırınca kendiliğinden de küçülür, böylece öneriler arasında gezinilebilir
- Videonun web oynatıcıda takılması durumunda "Yerel oynatıcı" önerisi
- Yedek arama ekranı (web arayüzü açılamazsa Innertube arama API'si ile çalışır)
- `⋮` → **Tanılama bilgisi**: WebView sürümü, sayfa adresi ve oynatıcı durumu
- Yerel oynatıcı 480p/360p akışları tercih eder (eski cihazlarda takılmayı azaltır)
- Eski cihazlar için: `minSdk 21`, multidex, `largeHeap`, düşük bellek kullanımı

## Derleme (GitHub Actions)

`.github/workflows/build-apk.yml` her `android/**` değişikliğinde APK üretir.

- Runner: `ubuntu-latest`, JDK 17, Gradle 8.5, Android SDK 33
- Komut: `gradle assembleDebug`
- Çıktı: `YouTubePlayer-debug.apk` (`SimpleYouTubePlayer-apk` artifact'i)

## Kurulum

1. APK'yı indirin (`YouTubePlayer-debug.apk`).
2. Eski sürüm kuruluysa **kaldırın** (imza farklı olabilir).
3. Bilinmeyen kaynaklara izin vererek kurun.

## Kullanım

- Üst çubuk: `‹` `›` `⟳` geri/ileri/yenile, `PiP` küçük oynatıcı, **Ses** ses-dublaj menüsü, `⋮` diğer seçenekler
- `⋮` → **Arama (yedek ekran)**: web arayüzü açılmadığında kullanılır
- `⋮` → **Yerel oynatıcıda aç (dublaj)**: açık videoyu dublaj seçimiyle yerel oynatıcıda açar
- `⋮` → **Tanılama bilgisi**: sorun bildirirken bu ekranı "Kopyala" ile paylaşabilirsiniz

## Notlar

- Google, WebView içinden hesap oturumunu bazen engelleyebilir; bu durumda yedek arama ekranı kullanılabilir.
- Uygulama `READ_PHONE_STATE` gibi hassas izinler istemez; ses odağına müdahale etmez
  (WebView kendi ses odağını yönetir).
