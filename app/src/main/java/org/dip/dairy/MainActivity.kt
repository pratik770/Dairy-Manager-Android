package org.dip.dairy

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import org.dip.dairy.data.DairyDatabase
import org.dip.dairy.ui.DairyManagerScreen

class MainActivity : ComponentActivity() {
    private lateinit var database: DairyDatabase

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        database = DairyDatabase(applicationContext)
        setContent {
            DairyManagerScreen(db = database)
        }
    }

    override fun onDestroy() {
        if (::database.isInitialized) {
            database.close()
        }
        super.onDestroy()
    }
}