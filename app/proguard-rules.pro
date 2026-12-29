# Hata raporlarında satır numaraları okunabilsin
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Yazı motoru (WebView) bu yöntemleri adıyla çağırır
-keepclassmembers class com.rdncgr.nakislik.** { @android.webkit.JavascriptInterface <methods>; }

# Arşiv okuyucunun yerel kodu Java sınıflarına adıyla ulaşır
-keep class me.zhanghai.android.libarchive.** { *; }
