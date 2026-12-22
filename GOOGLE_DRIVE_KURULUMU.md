# Google Drive kurulumu (bir kez yapılır)

Google, Drive'a yükleme yapan her uygulamanın bir Google Cloud projesinde tanıtılmasını ister. Ücretsizdir, kart bilgisi gerekmez.
Google ekranların yerini zaman zaman değiştirir; bir menüyü bulamazsanız üstteki arama kutusuna adını yazın.

1. **Proje:** https://console.cloud.google.com/projectcreate adresinde `VP3 Goruntuleyici` adıyla bir proje oluşturun ve
   sayfanın üstünde bu projenin seçili olduğunu denetleyin.
2. **Drive API:** https://console.cloud.google.com/apis/library/drive.googleapis.com sayfasında **Etkinleştir** (Enable) deyin.
3. **İzin ekranı:** https://console.cloud.google.com/auth/overview sayfasında **Başlayın** (Get started) deyin. Uygulama adı
   `VP3 Goruntuleyici`, destek e-postası kendi adresiniz, kitle (Audience) **Harici** (External).
4. **Yayınlama:** **Kitle** (Audience) sayfasında **Uygulamayı yayınla** (Publish app) deyin. "Test" durumunda kalırsa yalnızca
   eklediğiniz test kullanıcıları bağlanabilir ve izin 7 günde bir düşer.
5. **Kimlik:** https://console.cloud.google.com/auth/clients sayfasında **İstemci oluştur** (Create client), tür **Android**:
   - Paket adı: `com.vp3viewer.app`
   - SHA-1: `CC:57:24:CE:4A:67:D6:B8:9B:DB:06:D2:64:30:D6:F6:45:7F:16:6F`

Uygulamaya hiçbir şifre ya da anahtar girilmez; Google uygulamayı paket adı ve SHA-1 ile tanır.
Ayarların etkinleşmesi birkaç dakika sürebilir. Sonra uygulamada **⋮ → Google Drive → Bağlan** deyin.

## Hata mesajları
- **"Google Cloud kurulumu eksik ya da hatalı"**: 5. adımdaki paket adını ve SHA-1'i denetleyin.
- **"Google Drive API etkin değil"**: 2. adımı doğru projede yapın.

## İmza anahtarı
SHA-1, `app/imza.keystore` dosyasına aittir. Dosya Git'e eklenmez; **yedeğini alın**. Kaybolursa yeni sürüm eskisinin üzerine
kurulamaz ve 5. adım yeni SHA-1 ile yinelenir.
