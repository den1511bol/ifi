// IFI — developer: @yfeeeee
package dev.yfeeeee.ifi

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import dev.yfeeeee.ifi.ui.IfiApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { IfiApp() }
    }
}
