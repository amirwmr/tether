package app.tether.client.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import app.tether.client.model.telNumber

/** External requests prefill the keypad. Only a tap in the app can start a call. */
class DialActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val number = telNumber(intent?.data?.schemeSpecificPart)
        startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_NUMBER, number)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
