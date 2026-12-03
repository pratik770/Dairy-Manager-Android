package org.dip.dairy

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.dip.dairy.data.DairyDatabase
import org.dip.dairy.ui.DairyManagerScreen

class MainActivity : ComponentActivity() {
    private var database: DairyDatabase? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        try {
            val db = DairyDatabase(applicationContext)
            database = db
            setContent {
                DairyManagerScreen(db = db)
            }
        } catch (t: Throwable) {
            setContent {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.White)
                        .padding(16.dp)
                ) {
                    Text(
                        text = "Startup Error:\n${t::class.simpleName}: ${t.message ?: "Unknown error"}",
                        color = Color.Red
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        database?.close()
        database = null
        super.onDestroy()
    }
}