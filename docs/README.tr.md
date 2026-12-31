# One UI Home Tweaks

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · Türkçe · [Español](README.es.md)

Samsung One UI Home için Vector / LSPosed özelleştirme modülü. Ana ekran ve uygulama çekmecesi etiket renklerini, Son Kullanılanları, canlı duvar kağıdı entegrasyonunu, ses paneli temasını ve Hızlı Panel boyutlarını özelleştirin.

En güncel imzalı yayın APK'sını [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) veya [GitHub Releases](https://github.com/OneUI-Mods/OneUIHomeTweaks/releases/latest) üzerinden edinebilirsiniz.

Android 15 (API 35) ve üzeri 64 bit (`arm64-v8a`) Samsung Galaxy cihaz gerekir. Uyumlu Android 15 ve 16 cihazlarda kilit açma animasyonu, canlı duvar kağıdı sayfa bildirimleri ve saatin solunda tarih gösterimi (Android 16'da kilit açma duvar kağıdı animasyonu dahil) desteklenir; diğer özellikler Android 17 ve üzeri içindir.

Ana ekrandaki uygulama adları ve alt Finder alanı için her etiketin hemen arkasındaki arka plan parlaklığı analiz edilip aynı sayfada dahi okunaklı siyah veya beyaz renk seçilebilir; durum çubuğu renkleri değiştirilmez. 0.21.52 itibarıyla cam efektleri [Galaxy Glass Tools](https://github.com/OneUI-Mods/GalaxyGlassTools) uygulamasına taşınmıştır. Android 17+ cihazlarda **dokunmada 120 Hz tercih et**, hafifletilmiş geçiş animasyonları, boştayken önbellek temizliği ve Ana Ekran/Son Kullanılanlar bellek koruma özellikleri de sunulur (ilk iyileştirmeler için [0.21.235 sürüm notları](releases/0.21.235.md)).

## Ayarlar yapısı

Material 3 arayüzü tüm özellikleri 4 sekmede toplar:

| Sekme | Ayarlar |
|---|---|
| Ana Ekran | **Etiket renkleri ve duvar kağıdı**, **Animasyonlar ve davranış** (klasöre dönüş, dönüşte bulanıklığı atla, kilit açma), **Son Kullanılanlar** (canlı görünüm ve odak), **DIY Home** (hizalama, kaydetme, tanılama), **Bellek ve önbellek** (son ekran görüntüsü limiti 2–20, varsayılan 5) |
| Görünüm | **Hızlı Panel düzeni**, Galaxy Glass Tools kısayolu, **System UI** (ses paneli, tarih konumu, 120 Hz) ve **Duvar kağıdı ve stil** canlı önizleme |
| Durum | Her hedef sürecin durumu ve root erişimi kontrolü |
| Ayarlar | Tema, **Material You**, dil, hedefleri yeniden başlatma/güncelleme, çökme korumasını sıfırlama, lisanslar ve yardım |

## Desteklenen diller

Uygulama arayüzü **10 dili** destekler:

- English (`en`), 日本語 (`ja`), 한국어 (`ko`), 简体中文 (`zh-CN`), 繁體中文 (`zh-TW`), Русский (`ru`), Português (Brasil) (`pt-BR`), Bahasa Indonesia (`id`), Türkçe (`tr`) ve Español (`es`).

Varsayılan olarak cihaz dili kullanılır. Yalnızca bu uygulamanın dilini uygulama içi **Ayarlar → Dil** seçicisinden veya Android 13+ **Ayarlar → Uygulamalar → One UI Home Tweaks → Dil** yolundan değiştirebilirsiniz.

## Başlıca özellikler

| Özellik | Davranış |
|---|---|
| Ana ekran, Finder ve çekmece etiketleri | Konuma göre otomatik / duvar kağıdı rengine göre otomatik / siyah / beyaz / One UI varsayılanı; çekmecede varsayılan, siyah veya beyaz |
| Yakın simgeleri koru ve dönüşte bulanıklığı atla | Home Up dönüş animasyonunda yanlış gizlenen simgeleri düzeltir (varsayılan açık); duvar kağıdı bulanıklığını koruyup simge/widget bulanıklığını kapatır (varsayılan kapalı) |
| Son Kullanılanlarda canlı son uygulama ve odak | Android 17 hareketlerinde son uygulamanın deneysel canlı gösterimi; odak kaybı bildirimi kontrolü (bastırma için MultiStar odak koruma gerekir, oyunları tek tek kapsama eklemek gerekmez) |
| Circle to Search ve hareket çubuğunu gizle | Yalnızca özel arama görevini (varsayılan açık) ve hareketli gezinmede alt çubuğu gizler |
| DIY Home simge hizalama ve koruma | Widget/çıkartmaları serbest bırakıp uygulama ve klasörleri ızgaraya hizalar, düzeni kaydeder, widget çakışmasını önler ve döndürme koruması/tanı günlüğü sunar |
| Klasöre dönüş ve canlı duvar kağıdı | Yukarı kaydırmada klasöre dönüş seçimi, sayfa bildirimleri (Home Up freestyle dahil), canlı önizleme ve MultiplePictureWallpaper dikey kilidi |
| Hızlı Panel, ses paneli ve tarih | Android 16 tarzı ortak arka plan, çubuk/düğme boyutu (%25–200), ses paneli teması (Sound Assistant dahil) ve saatin solunda tarih |

## Gereksinimler ve kurulum

- Android 15 (`minSdk 35`) ve üzeri `arm64-v8a` Samsung Galaxy (`targetSdk 37`; tam özellik seti Android 17 / One UI 9+).
- Modern libxposed API 102 destekli Xposed ortamı (ör. Vector; legacy API 82 desteklenmez).
- Hedef süreçleri yeniden yüklemek ve çökme korumasını sıfırlamak için mevcut root gerekir. One UI Live Colors'tan geçiş için [geçiş kılavuzuna (Japonca)](package-migration.md) bakın.

1. [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) veya [GitHub Releases](https://github.com/OneUI-Mods/OneUIHomeTweaks/releases/latest) üzerinden imzalı APK'yı yükleyin.
2. Vector'da modülü etkinleştirip yalnızca gereken hedefleri seçin:
   - **One UI Home** (`com.sec.android.app.launcher`): kilit açma, bulanıklık atlama, 120 Hz (Ana Ekran), etiket renkleri, sayfa bildirimi, DIY Home, canlı Son Kullanılanlar ve çubuk gizleme
   - **System UI** (`com.android.systemui`): Hızlı Panel, ses paneli, saatin solunda tarih, 120 Hz (bildirim paneli)
   - **Duvar kağıdı ve stil** (`com.samsung.android.app.dressroom`): canlı duvar kağıdı önizlemesi
   - **MultiplePictureWallpaper** (`jp.kamesan.android.multiple_picture_wallpaper_2`): dikey kilit ve döndürme düzeltmeleri (isteğe bağlı)
   - **Android Sistemi** (`system`): Son Kullanılanlar odak bildirimi, Ana Ekran/Son Kullanılanlar bellek koruma, ekran görüntüsü limiti (bkz. [tasarım ve sınırlar (Japonca)](recents-focus.md))
3. **Ayarlar → Hedefleri yeniden başlat veya güncelle** ile hedefleri yenileyip **Durum** sekmesinden doğrulayın.

Yayın APK'ları yalnızca `arm64-v8a`, R8 küçültme, özelliğe göre bölünmüş DexKit profilleri ve 10 dil için `localeFilters` ile optimize edilir. Geliştirici animasyon ölçekleri, uygulama bazlı ses ve Uygulamalar listesi hızlandırma [Galaxy Settings Tools](https://github.com/OneUI-Mods/GalaxySettingsTools) kapsamındadır.

## Sorun giderme ve lisans

Tekrarlanan başlangıç çökmelerinde `CrashGuard` ve `SystemServerCrashGuard` ilgili hedefin hook'larını otomatik duraklatır (arka plan ANR'leri sayılmaz); güncellemelerde veya **Ayarlar → Çökme koruması → Çökme korumasını sıfırla** ile sıfırlanır. Sorunları [Issues](https://github.com/OneUI-Mods/OneUIHomeTweaks/issues) üzerinden bildirin.

Özgün kod [MIT License](../LICENSE) kapsamındadır; üçüncü taraf lisansları [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) ve **Ayarlar → Lisanslar** altında yer alır.

## Geliştirmeye destek olun

Bu projeyi yararlı bulduysanız çalışmalarıma [GitHub Sponsors](https://github.com/sponsors/ryuya0124) üzerinden destek olabilirsiniz.

[![Geliştirmeye destek olun](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
