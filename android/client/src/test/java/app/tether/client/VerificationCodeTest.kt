package app.tether.client

import app.tether.client.model.VerificationCode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VerificationCodeTest {
    @Test fun matchesTheSharedOtpVectors() {
        val json = checkNotNull(javaClass.classLoader?.getResourceAsStream("vectors.json"))
            .bufferedReader().use { it.readText() }
        val vectors = JSONObject(json).getJSONArray("otp")
        for (i in 0 until vectors.length()) {
            val vector = vectors.getJSONObject(i)
            val text = vector.getString("text")
            assertEquals(text, if (vector.isNull("code")) null else vector.getString("code"), VerificationCode.extract(text))
        }
    }

    @Test fun copiesOnlyDigitsAndChoosesTheCodeAmongOtherNumbers() {
        val examples = mapOf(
            "Your one-time password is 00001234" to "00001234",
            "OTP:482913" to "482913",
            "Your verification code: ٠١٢-٣٤٥" to "012345",
            "۴۸۲ ۹۱۳ is your code" to "482913",
            "Paid 12,500 USD on 23/11/2024. Your code 445566" to "445566",
            "رمز پویای خرید: ۳۸۴۷۲۱\nمبلغ: ۲٬۵۰۰٬۰۰۰ ریال\nزمان: ۱۴:۰۵" to "384721",
            "کد تأیید ورود:\n٧٢٠٣\nتاریخ: ۱۴۰۳/۰۸/۳۰" to "7203",
            "اعتبار: ۳۰۰۰ ثانیه\nکد: ۷۷۴۱" to "7741"
        )
        for ((text, code) in examples) assertEquals(text, code, VerificationCode.extract(text))
    }

    @Test fun ignoresAmountsDatesPhoneNumbersAndOrdinarySms() {
        val examples = listOf(
            "Your package is shipping on route 482913.",
            "Your code is 12",
            "Your code is 123456789",
            "Code notice\nCard: 1234",
            "Code notice\nDate: 1403-08-30 at 14:35",
            "Code notice\nTime: 02:1234",
            "Code notice\nAmount: 5000 IRR",
            "Code notice\nAmount: 1,250,000",
            "Code notice\nPhone: +12345678",
            "رمز پویا\nکارت: ۶۰۳۷**۱۲۳۴",
            "Code notice. Please contact customer support about delivery. Ref 482913"
        )
        for (text in examples) assertNull(text, VerificationCode.extract(text))
    }
}
