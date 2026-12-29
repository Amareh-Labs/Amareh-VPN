package ir.amareh.vpn.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import androidx.appcompat.app.AppCompatActivity
import ir.amareh.vpn.data.PrefsStore
import ir.amareh.vpn.databinding.ActivitySplashBinding

/**
 * Exact clone of the Amareh Labs splash sequence from the Still project:
 * Phase 1: Yellow Amareh Labs mark + split-word glide ("AMAREH" <- | -> "LABS") + "PRESENTS"
 * Phase 2: App reveal + minimal hairline loading bar + "BY AMAREH LABS" footer
 */
@SuppressLint("CustomSplashScreen")
class SplashActivity : AppCompatActivity() {

    private lateinit var b: ActivitySplashBinding
    private val handler = Handler(Looper.getMainLooper())
    private var navigated = false
    private val smoothEase = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivitySplashBinding.inflate(layoutInflater)
        setContentView(b.root)

        applyPalette()
        startBrandSequence()
    }

    private fun applyPalette() {
        val settings = PrefsStore(this).loadSettings()
        val p = ThemeManager.palette(settings.theme)
        val dp = resources.displayMetrics.density

        window.statusBarColor = p.bg
        window.navigationBarColor = p.bg
        b.splashRoot.setBackgroundColor(p.bg)
        b.txtAmarehLeft.setTextColor(p.textPrimary)
        b.txtAmarehRight.setTextColor(p.textSecondary)
        b.txtAmarehSub.setTextColor(p.textMuted)
        b.txtAppTitle.setTextColor(p.textPrimary)
        b.txtAppSub.setTextColor(p.textSecondary)
        b.txtSplashFooter.setTextColor(p.textMuted)

        b.loadingTrack.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f * dp
            setColor(p.cardStroke)
        }
        b.loadingFill.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f * dp
            setColor(p.textPrimary)
        }
    }

    private fun startBrandSequence() {
        val dp = resources.displayMetrics.density

        // Phase 1: Amareh Labs mark + split-word glide ("AMAREH" <- | -> "LABS")
        b.imgAmarehLogo.scaleX = 0.88f
        b.imgAmarehLogo.scaleY = 0.88f
        b.imgAmarehLogo.translationY = 8f * dp
        b.imgAmarehLogo.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setDuration(480L)
            .setInterpolator(smoothEase)
            .start()

        b.txtAmarehLeft.translationX = -18f * dp
        b.txtAmarehLeft.animate()
            .alpha(1f)
            .translationX(0f)
            .setStartDelay(120L)
            .setDuration(520L)
            .setInterpolator(smoothEase)
            .start()

        b.txtAmarehRight.translationX = 18f * dp
        b.txtAmarehRight.animate()
            .alpha(1f)
            .translationX(0f)
            .setStartDelay(160L)
            .setDuration(520L)
            .setInterpolator(smoothEase)
            .start()

        b.txtAmarehSub.animate()
            .alpha(1f)
            .setStartDelay(320L)
            .setDuration(380L)
            .start()

        // Phase 2: Transition smoothly to Amareh VPN + thin editorial fill bar
        handler.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            b.groupAmareh.animate()
                .alpha(0f)
                .translationY(-10f * dp)
                .setDuration(300L)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction { b.groupAmareh.visibility = View.GONE }
                .start()

            b.groupApp.visibility = View.VISIBLE
            b.groupApp.translationY = 14f * dp
            b.groupApp.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(140L)
                .setDuration(460L)
                .setInterpolator(smoothEase)
                .start()

            b.txtSplashFooter.animate()
                .alpha(1f)
                .setStartDelay(280L)
                .setDuration(400L)
                .start()

            // Fill minimal loading bar smoothly
            b.loadingTrack.post {
                val targetW = b.loadingTrack.width
                if (targetW > 0) {
                    ValueAnimator.ofInt(0, targetW).apply {
                        duration = 820L
                        startDelay = 200L
                        interpolator = smoothEase
                        addUpdateListener { anim ->
                            val lp = b.loadingFill.layoutParams
                            lp.width = anim.animatedValue as Int
                            b.loadingFill.layoutParams = lp
                        }
                        start()
                    }
                }
            }
        }, 1050L)

        // Phase 3: Enter app cleanly
        handler.postDelayed({
            navigateNext()
        }, 2250L)
    }

    private fun navigateNext() {
        if (navigated || isFinishing || isDestroyed) return
        navigated = true
        startActivity(Intent(this, MainActivity::class.java))
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        finish()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
