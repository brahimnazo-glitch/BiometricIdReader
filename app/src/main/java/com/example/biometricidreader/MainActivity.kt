package com.example.biometricidreader

import android.app.PendingIntent
import android.content.Intent
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.example.biometricidreader.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var nfcAdapter: NfcAdapter? = null
    private lateinit var pendingIntent: PendingIntent

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        nfcAdapter = NfcAdapter.getDefaultAdapter(this)

        val intent = Intent(this, javaClass).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE
        } else {
            0
        }
        pendingIntent = PendingIntent.getActivity(this, 0, intent, flags)

        binding.btnEnableNfc.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NFC_SETTINGS))
        }

        val updateReadyHint = { updateNfcStatus() }
        binding.etDocNumber.doAfterTextChanged { updateReadyHint() }
        binding.etDob.doAfterTextChanged { updateReadyHint() }
        binding.etExpiry.doAfterTextChanged { updateReadyHint() }

        updateNfcStatus()
    }

    override fun onResume() {
        super.onResume()
        updateNfcStatus()
        nfcAdapter?.let { adapter ->
            if (adapter.isEnabled) {
                val techLists = arrayOf(arrayOf(IsoDep::class.java.name))
                adapter.enableForegroundDispatch(this, pendingIntent, null, techLists)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        nfcAdapter?.disableForegroundDispatch(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (NfcAdapter.ACTION_TECH_DISCOVERED == intent.action ||
            NfcAdapter.ACTION_TAG_DISCOVERED == intent.action
        ) {
            val tag: Tag? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(NfcAdapter.EXTRA_TAG, Tag::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(NfcAdapter.EXTRA_TAG)
            }
            val isoDep = IsoDep.get(tag)
            if (isoDep != null) {
                handleIsoDepTag(isoDep)
            }
        }
    }

    private fun isMrzInputValid(): Boolean {
        val doc = binding.etDocNumber.text?.toString()?.trim().orEmpty()
        val dob = binding.etDob.text?.toString()?.trim().orEmpty()
        val exp = binding.etExpiry.text?.toString()?.trim().orEmpty()
        return doc.isNotEmpty() && dob.length == 6 && exp.length == 6
    }

    private fun updateNfcStatus() {
        val adapter = nfcAdapter
        if (adapter == null) {
            binding.tvStatus.text = getString(R.string.status_nfc_unavailable)
            binding.btnEnableNfc.visibility = View.GONE
            return
        }
        if (!adapter.isEnabled) {
            binding.tvStatus.text = getString(R.string.status_nfc_disabled)
            binding.btnEnableNfc.visibility = View.VISIBLE
            return
        }
        binding.btnEnableNfc.visibility = View.GONE
        binding.tvStatus.text = if (isMrzInputValid()) {
            getString(R.string.status_ready)
        } else {
            getString(R.string.status_enter_data)
        }
    }

    private fun handleIsoDepTag(isoDep: IsoDep) {
        if (!isMrzInputValid()) {
            binding.tvStatus.text = getString(R.string.err_incomplete_mrz)
            return
        }

        val docNumber = binding.etDocNumber.text.toString().trim()
        val dob = binding.etDob.text.toString().trim()
        val expiry = binding.etExpiry.text.toString().trim()

        binding.progressBar.visibility = View.VISIBLE
        binding.tvStatus.text = getString(R.string.status_reading)
        binding.cardResult.visibility = View.GONE

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    NfcCardReader.readCard(isoDep, docNumber, dob, expiry)
                }
            }

            binding.progressBar.visibility = View.GONE

            result.onSuccess { data ->
                binding.tvStatus.text = getString(R.string.status_success)
                displayCardData(data)
            }.onFailure { error ->
                binding.tvStatus.text = "خطأ أثناء القراءة: ${error.localizedMessage ?: "تأكد من صحة البيانات وعدم تحريك البطاقة"}"
            }
        }
    }

    private fun displayCardData(data: BiometricCardData) {
        binding.cardResult.visibility = View.VISIBLE
        if (data.faceImage != null) {
            binding.ivFacePhoto.setImageBitmap(data.faceImage)
            binding.ivFacePhoto.visibility = View.VISIBLE
        } else {
            binding.ivFacePhoto.visibility = View.GONE
        }

        val details = buildString {
            appendLine("الاسم: ${data.firstName}")
            appendLine("اللقب: ${data.lastName}")
            data.fullNameArabicOrLocal?.let { appendLine("الاسم الكامل (DG11): $it") }
            appendLine("رقم الوثيقة: ${data.documentNumber}")
            data.personalNumber?.let { appendLine("الرقم الوطني (NIN): $it") }
            appendLine("تاريخ الميلاد: ${data.dateOfBirth}")
            appendLine("تاريخ الانتهاء: ${data.dateOfExpiry}")
            appendLine("الجنس: ${data.gender}")
            appendLine("الجنسية: ${data.nationality}")
            appendLine("الدولة المُصدرة: ${data.issuingState}")
            data.placeOfBirth?.let { appendLine("مكان الميلاد: $it") }
            data.address?.let { appendLine("العنوان: $it") }
        }
        binding.tvCardDetails.text = details.trim()
    }
}
