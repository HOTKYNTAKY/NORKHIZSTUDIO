package dev.leonlatsch.photok.branding

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import dev.leonlatsch.photok.R
import dev.leonlatsch.photok.main.ui.MainActivity

/** A brief, non-interactive credit screen shown only for a normal launcher start. */
class BrandSplashActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xff14151d.toInt())
        }
        container.addView(TextView(this).apply {
            text = getString(R.string.app_launcher_name)
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(0xffffffff.toInt())
        })
        container.addView(TextView(this).apply {
            text = getString(R.string.brand_splash_credit)
            textSize = 17f
            gravity = Gravity.CENTER
            setTextColor(0xffdedee8.toInt())
        })
        setContentView(container)

        container.postDelayed({
            if (!isFinishing && !isDestroyed) {
                startActivity(Intent(this, MainActivity::class.java))
                finish()
            }
        }, 1200L)
    }
}
