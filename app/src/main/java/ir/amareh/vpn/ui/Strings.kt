package ir.amareh.vpn.ui

import ir.amareh.vpn.model.ConnectionPhase

class Strings(private val lang: String) {
    val isFa: Boolean get() = lang != "en"

    fun t(fa: String, en: String): String = if (isFa) fa else en

    val appTagline get() = t("تونل اختصاصی SSTP برای اندروید", "Native SSTP VPN Tunnel for Android")
    val navHome get() = t("اتصال", "Connect")
    val navFree get() = t("رایگان", "Free")
    val navServers get() = t("سرورها", "Servers")
    val navSettings get() = t("تنظیمات", "Settings")

    val freeTitle get() = t("سرویس رایگان SSTP", "Free SSTP Servers")
    val freeRefresh get() = t("به‌روزرسانی", "Refresh")
    val freePingAll get() = t("پینگ همه", "Ping All")
    val freeLoading get() = t("در حال دریافت سرورها...", "Fetching servers...")
    val freeEmpty get() = t("سروری پیدا نشد. اینترنت را بررسی و رفرش کنید.", "No servers found. Check connection & refresh.")
    val freeConnect get() = t("اتصال", "Connect")
    val freeSave get() = t("ذخیره", "Save")
    val freeSaved get() = t("در سرورها ذخیره شد", "Saved to Servers")
    val freeServerCount: (Int) -> String = { n -> t("$n سرور", "$n servers") }
    val freeIpSpeedNote get() = t(
        "منبع خودکار: VPN Gate • برای IPSpeed روی دکمه بالا بزنید",
        "Auto source: VPN Gate • Tap IPSpeed for browser list"
    )

    val noServerTitle get() = t("هنوز سروری اضافه نکردید", "No server configured yet")
    val noServerSub get() = t("آدرس سرور SSTP، یوزرنیم و پسورد ویندوزتان را وارد کنید", "Add your Windows SSTP server address, username & password")
    val addServer get() = t("افزودن سرور", "Add Server")
    val quickImport get() = t("ورود سریع کد", "Quick Import")

    val tapToConnect get() = t("برای اتصال لمس کنید", "Tap to connect")
    val tapToDisconnect get() = t("برای قطع اتصال لمس کنید", "Tap to disconnect")
    val cancelConnect get() = t("لغو اتصال", "Cancel")

    val download get() = t("دانلود", "Download")
    val upload get() = t("آپلود", "Upload")
    val duration get() = t("مدت اتصال", "Duration")
    val tunnelIp get() = t("آی‌پی تونل", "Tunnel IP")
    val ping get() = t("پینگ", "Ping")
    val totalTraffic get() = t("مصرف کل", "Total")

    val serversTitle get() = t("سرورهای ذخیره‌شده", "Saved Servers")
    val pingAll get() = t("تست پینگ", "Test Ping")
    val activeBadge get() = t("انتخاب‌شده", "Active")
    val edit get() = t("ویرایش", "Edit")
    val delete get() = t("حذف", "Delete")
    val share get() = t("کپی کد", "Copy")

    val settingsTitle get() = t("تنظیمات و ظاهر", "Settings & Appearance")
    val themeTitle get() = t("تم ظاهری", "App Theme")
    val languageTitle get() = t("زبان برنامه", "Language")
    val networkTitle get() = t("تنظیمات شبکه", "Network")
    val dnsLabel get() = t("DNS دلخواه (خالی = خودکار)", "Custom DNS (blank = auto)")
    val mtuLabel get() = t("MTU تونل", "Tunnel MTU")
    val autoReconnect get() = t("اتصال مجدد خودکار", "Auto-reconnect")
    val autoReconnectSub get() = t("در صورت قطع شدن اینترنت، دوباره وصل می‌شود", "Automatically reconnect if the link drops")
    val bypassLan get() = t("عبور مستقیم شبکه محلی (LAN)", "Bypass local LAN traffic")
    val bypassLanSub get() = t("دسترسی به مودم و دستگاه‌های وای‌فای حفظ می‌شود", "Keep direct access to local Wi-Fi devices")
    val saveSettings get() = t("ذخیره تنظیمات", "Save Settings")
    val settingsSaved get() = t("تنظیمات ذخیره شد", "Settings saved")

    val logsTitle get() = t("لاگ زنده پروتکل SSTP", "Live SSTP Protocol Log")
    val copyLogs get() = t("کپی", "Copy")
    val clearLogs get() = t("پاک‌سازی", "Clear")
    val logsCopied get() = t("لاگ کپی شد", "Logs copied")

    val dialogNewServer get() = t("افزودن سرور SSTP جدید", "Add SSTP Server")
    val dialogEditServer get() = t("ویرایش سرور SSTP", "Edit SSTP Server")
    val fieldName get() = t("نام دلخواه (مثلاً Japan IPSpeed)", "Label (e.g. Japan IPSpeed)")
    val fieldServer get() = t("آدرس / کد سرور (با یا بدون پورت)", "Server / Host:Port")
    val fieldUsername get() = t("نام کاربری (Username)", "Username")
    val fieldPassword get() = t("رمز عبور (Password)", "Password")
    val fieldDomain get() = t("دامنه (اختیاری)", "Domain (optional)")
    val fieldIgnoreSsl get() = t("نادیده گرفتن گواهی SSL (پیشنهادی برای SoftEther)", "Ignore SSL certificate (SoftEther / VPN Gate)")
    val save get() = t("ذخیره", "Save")
    val cancel get() = t("انصراف", "Cancel")

    val importTitle get() = t("ورود سریع با کد یا متن", "Quick Import")
    val importHint get() = t(
        "فرمت‌های پشتیبانی‌شده:\nhost:port|user|pass|name\nsstp://user:pass@host:port#name\nیا متن چندخطی Server / Username / Password",
        "Supported formats:\nhost:port|user|pass|name\nsstp://user:pass@host:port#name\nor multi-line Server / Username / Password"
    )
    val importBtn get() = t("افزودن سرور", "Import")
    val importFailed get() = t("فرمت وارد شده معتبر نیست", "Could not parse server format")
    val profileCopied get() = t("کد اشتراک سرور کپی شد", "Profile share code copied")
    val profileDeleted get() = t("سرور حذف شد", "Server deleted")
    val enterServerError get() = t("لطفاً آدرس سرور را وارد کنید", "Please enter a server address")
    val enterCredsError get() = t("لطفاً یوزرنیم و پسورد را وارد کنید", "Please enter username and password")

    fun phaseText(phase: ConnectionPhase): String = when (phase) {
        ConnectionPhase.DISCONNECTED -> t("آماده اتصال", "Ready to Connect")
        ConnectionPhase.RESOLVING -> t("در حال یافتن آدرس سرور...", "Resolving server...")
        ConnectionPhase.TLS_HANDSHAKE -> t("در حال ایجاد تونل امن TLS...", "TLS handshake...")
        ConnectionPhase.SSTP_HANDSHAKE -> t("در حال مذاکره SSTP...", "SSTP negotiation...")
        ConnectionPhase.PPP_NEGOTIATING -> t("در حال تنظیم PPP / LCP...", "Negotiating PPP...")
        ConnectionPhase.AUTHENTICATING -> t("در حال احراز هویت MS-CHAPv2...", "Authenticating...")
        ConnectionPhase.IP_CONFIG -> t("در حال دریافت IP و DNS...", "Configuring IP & DNS...")
        ConnectionPhase.CONNECTED -> t("متصل و ایمن", "Connected & Protected")
        ConnectionPhase.RECONNECTING -> t("در حال اتصال مجدد...", "Reconnecting...")
        ConnectionPhase.DISCONNECTING -> t("در حال قطع اتصال...", "Disconnecting...")
        ConnectionPhase.ERROR -> t("خطا در اتصال", "Connection Failed")
    }
}
