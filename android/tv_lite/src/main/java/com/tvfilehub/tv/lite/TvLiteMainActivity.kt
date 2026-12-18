package com.tvfilehub.tv.lite

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.tvfilehub.tv.lite.navigation.TvLiteNavHost
import com.tvfilehub.tv.lite.ui.theme.TVFileHubTvLiteTheme

class TvLiteMainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TVFileHubTvLiteTheme {
                TvLiteNavHost()
            }
        }
    }
}
