package com.example.bookingregister.ui.shell

import android.graphics.Color
import android.view.View
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.bookingregister.R

/** Only the shell root owns the system-bar/cutout insets. */
internal fun AppCompatActivity.configurePmsShellWindow() {
    enableEdgeToEdge(
        statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.WHITE),
        navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.WHITE)
    )
    val root: View = findViewById(R.id.pmsShellRoot)
    ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
        val bars = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        )
        view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        // Prevent a second system-bar inset being applied by BottomNavigationView.
        WindowInsetsCompat.CONSUMED
    }
    ViewCompat.requestApplyInsets(root)
}
