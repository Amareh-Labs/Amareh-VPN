<div align="center">

<img src="./docs/cover.png" alt="Amareh VPN — Amareh Labs" width="840" />

# Amareh VPN — کلاینت اختصاصی SSTP و VLESS + Reality برای اندروید

**یک اپلیکیشن VPN بومی، سریع و مدرن از استودیو [Amareh Labs](https://github.com/Amareh-Labs) با موتور داخلی MS-SSTP و هسته بومی `Xray-core` (VLESS + Reality).**

[![Latest Release](https://img.shields.io/github/v/release/Amareh-Labs/Amareh-VPN?label=Download%20APK&color=f9d824&style=for-the-badge)](https://github.com/Amareh-Labs/Amareh-VPN/releases/latest)
[![Platform](https://img.shields.io/badge/Android-8.0%2B%20(API%2026--34)-0d0d0d?style=for-the-badge&logo=android&logoColor=f9d824)](https://github.com/Amareh-Labs/Amareh-VPN/releases/latest)
[![Cores](https://img.shields.io/badge/Cores-MS--SSTP%20%2B%20Xray--core-4ade80?style=for-the-badge)](https://github.com/Amareh-Labs/Amareh-VPN)

</div>

---

<div dir="rtl">

## معرفی اپلیکیشن

اتصال به سرورهای **MS-SSTP** ویندوز (مثل سرورهای `VPN Gate` و `IPSpeed`) در حالت عادی روی اندروید پشتیبانی نمی‌شود. **Amareh VPN** این مشکل را با یک پیاده‌سازی خالص **Kotlin** برای پروتکل MS-SSTP و هم‌زمان یک هسته بومی **Xray-core** برای **VLESS + Reality** حل می‌کند؛ همه در یک اپلیکیشن سبک با رابط کاربری دوزبانه (فارسی/انگلیسی) و **۱۳ تم اختصاصی**.

<div align="center">
  <img src="./docs/screenshot-connected.png" alt="Amareh VPN Connected — Low Ping" width="320" />
</div>

### امکانات کلیدی

- **موتور اختصاصی MS-SSTP (خالص Kotlin):** پشتیبانی کامل از `TLS`، `SSTP_DUPLEX_POST`، `PPP / LCP`، احراز هویت `MS-CHAPv2 / PAP` و `IPCP` مستقیماً روی `VpnService` اندروید بدون نیاز به اپ جانبی.
- **هسته داخلی واقعی `Xray-core` (VLESS + Reality):** اتصال یک‌لمسی به کانفیگ‌های `vless://` (پشتیبانی از `Reality`، `TLS`، `TCP`، `WS`، `gRPC` و `xtls-rprx-vision`) با تونل بومی `TUN` اندروید و فرمت جدید `Xray-core v26+`.
- **تب سرویس رایگان (`SSTP` | `VLESS`):**
  - بیش از **۱۵۰ سرور رایگان SSTP** دسته‌بندی‌شده بر اساس کشور (ژاپن، کره جنوبی، روسیه، آمریکا و…)
  - **۸۴ کانفیگ رایگان VLESS + Reality** دسته‌بندی‌شده بر اساس کشور با پرچم، پینگ زنده، ذخیره و اتصال یک‌لمسی
- **پینگ زنده و نمودار سرعت لحظه‌ای:** نمایش لحظه‌ای `Download` / `Upload`، مصرف کل، `Sparkline` زنده، آی‌پی تونل و **پینگ واقعی** روی صفحه اصلی و نوتیفیکیشن.
- **۱۳ تم اختصاصی + دوزبانه (RTL/LTR):** شامل تم امضای استودیو **Amareh Editorial** (`#0d0d0b` / `#f9d824`)، `Ember`، `FX Glass`، `Violet`، `Emerald`، `Tokyo`، `Gold` و غیره.
- **صفحه ورود اختصاصی Amareh Labs:** لودینگ دومرحله‌ای دقیقاً هماهنگ با اکوسیستم اپلیکیشن‌های استودیو.
- **بهینه‌سازی مصرف باتری و CPU:** مسدودسازی هوشمند ترافیک اضافی `QUIC (UDP:443)` و جلوگیری از لوپ ترافیک (`addDisallowedApplication`) و پشتیبانی از `blocking TUN` برای مصرف حداقل CPU.

---

## دانلود و نصب نسخه اندروید (APK)

1. به بخش **[Releases](https://github.com/Amareh-Labs/Amareh-VPN/releases/latest)** بروید و آخرین فایل **`AmarehVPN-v1.3.1.apk`** را دانلود کنید.
2. فایل را روی گوشی اندروید (`8.0` به بالا) نصب نمایید.
3. از تب **رایگان (`Free`)** یک سرور **SSTP** یا کانفیگ **VLESS + Reality** را انتخاب کرده و روی **اتصال** بزنید، یا سرور/کانفیگ اختصاصی خود را از تب **سرورها (`Servers`)** اضافه کنید.

---

## ساخت از سورس (Build from Source)

برای بیلد پروژه، فایل کتابخانه بومی `libv2ray.aar` (نسخه `v26.12.22`) را از [AndroidLibXrayLite](https://github.com/2dust/AndroidLibXrayLite/releases/tag/v26.12.22) دانلود کرده و در مسیر زیر قرار دهید:

```text
app/libs/libv2ray.aar
```

سپس با Android Studio یا Gradle بیلد بگیرید:

```bash
./gradlew :app:assembleRelease
```

---

## ساختار پروژه

- `protocol/` — پیاده‌سازی کامل پروتکل MS-SSTP (`Md4`, `DesCipher`, `MsChapV2`, `SstpCrypto`, `SstpPacket`, `PppLayer`, `SstpSession`, `ServerProbe`)
- `service/` — سرویس `AmarehVpnService` (مدیریت هم‌زمان تونل `SSTP` و `Xray-core` VLESS) و کاشی سریع `VpnTileService`
- `model/` — مدل‌های پروفایل (`VpnProfile`)، کانفیگ `VlessConfig` (تولید JSON تخت `Xray-core v26+`)، تنظیمات و وضعیت زنده (`VpnStateBus`)
- `data/` — ذخیره‌سازی محلی (`PrefsStore`) و دریافت سرورهای رایگان (`FreeServerRepository`)
- `ui/` — صفحه شروع (`SplashActivity`)، صفحه اصلی (`MainActivity`)، ۱۳ تم (`ThemeManager`)، آداپترهای آکاردئون `SSTP` و `VLESS`، نمودار `SpeedSparklineView` و دکمه `VpnShieldPulseView`

</div>

---

<div align="center">

ساخته‌شده توسط استودیو **[Amareh Labs](https://github.com/Amareh-Labs)** • [کانال تلگرام](https://t.me/Amareh_Labs) • [پشتیبانی](https://t.me/AmarehLabs)

</div>
