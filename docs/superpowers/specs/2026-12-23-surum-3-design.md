# VP3 Görüntüleyici 3.0 — tasarım

Durum: kullanıcı 23.12.2026'da onayladı ("Evet, başla").

## Amaç
Desenleri paylaşmak, telefon sıfırlansa da kategorileri Drive'dan geri almak, klasör seçmeden cihazdaki bütün desenleri görmek ve daha güzel bir görünüm.

## Kararlar
- **Paylaşma:** desen ekranında ve çoklu seçimde; asıl dosya ya da resim olarak. Uygulama ayrıca başka uygulamaların paylaşım listesinde de çıkar.
- **Telefon sekmesi:** telefon, SD kart ve erişilebilen USB'deki bütün desenler; "Tümü" ya da desen içeren klasörler. "Tüm dosyalara erişim" izni gerekir (Android 8–10'da depolama izni). `Android/data`, `Android/obb` ve gizli klasörler taranmaz.
- **Yedek:** yalnızca kategoriler (boş olanlar dahil) ve ayarlar (kumaş, sıralama, kasnak filtresi). Yeni telefonda bağlanınca geri yükleme sorulur; Yedek sekmesinden de başlatılabilir. Uygulamadan silinenler geri gelmez.
- **Görünüm:** Material 3, mor ana renk, açık/koyu tema, altta Telefon / Kategoriler / Yedek.

## Hedef dışı
Desen düzenleyici, kategorilere eklenmemiş dosyaların yedeklenmesi, makineye WiFi ile gönderme.

## Yaklaşımlar
1. **Material bileşenleri, mevcut View ekranları (seçilen):** denenmiş mantık korunur.
2. Jetpack Compose: esnek, ama bütün ekranlar baştan yazılır.

## Yedek kaydı
Drive'da `VP3 Görüntüleyici/yedek.json`: `{"silinen": {"<klasör id>" | "<klasör id>/<md5>": true}, "ayarlar": {...}}`.
İçerik listesi yerine silinenler tutulur: 2.2'nin yedekleri de geri yüklenir ve aynı hesabı kullanan iki telefon birbirinin desenlerini silmiş saymaz.
Desen dosyaları Drive'da hiçbir zaman silinmez ya da ezilmez; yalnızca `yedek.json` güncellenir.
