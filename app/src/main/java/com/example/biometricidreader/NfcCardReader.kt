package com.example.biometricidreader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.nfc.tech.IsoDep
import com.gemalto.jp2.JP2Decoder
import net.sf.scuba.smartcards.CardService
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.jmrtd.BACKey
import org.jmrtd.PassportService
import org.jmrtd.lds.CardAccessFile
import org.jmrtd.lds.PACEInfo
import org.jmrtd.lds.icao.DG11File
import org.jmrtd.lds.icao.DG1File
import org.jmrtd.lds.icao.DG2File
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.security.Security

object NfcCardReader {

    init {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.insertProviderAt(BouncyCastleProvider(), 1)
        }
    }

    /**
     * Reads ICAO 9303 biometric ID card data via IsoDep.
     *
     * @param isoDep Connected IsoDep NFC tag
     * @param documentNumber Document / ID number (as printed in MRZ)
     * @param dateOfBirthYYMMDD Date of birth in YYMMDD format (e.g. "950821")
     * @param dateOfExpiryYYMMDD Date of expiry in YYMMDD format (e.g. "300820")
     */
    fun readCard(
        isoDep: IsoDep,
        documentNumber: String,
        dateOfBirthYYMMDD: String,
        dateOfExpiryYYMMDD: String
    ): BiometricCardData {
        isoDep.timeout = 10_000
        val cardService = CardService.getInstance(isoDep)
        cardService.open()

        val passportService = PassportService(
            cardService,
            PassportService.NORMAL_MAX_TRANCEIVE_LENGTH,
            PassportService.DEFAULT_MAX_BLOCKSIZE,
            false,
            false
        )
        passportService.open()

        val bacKey = BACKey(
            documentNumber.trim().uppercase(),
            dateOfBirthYYMMDD.trim(),
            dateOfExpiryYYMMDD.trim()
        )

        var paceSucceeded = false
        try {
            val cardAccessFile = CardAccessFile(
                passportService.getInputStream(PassportService.EF_CARD_ACCESS)
            )
            for (securityInfo in cardAccessFile.securityInfos) {
                if (securityInfo is PACEInfo) {
                    passportService.doPACE(
                        bacKey,
                        securityInfo.objectIdentifier,
                        PACEInfo.toParameterSpec(securityInfo.parameterId),
                        null
                    )
                    paceSucceeded = true
                    break
                }
            }
        } catch (_: Exception) {
            // Card does not support PACE or EF.CardAccess is absent; fall back to BAC.
        }

        passportService.sendSelectApplet(paceSucceeded)

        if (!paceSucceeded) {
            try {
                passportService.getInputStream(PassportService.EF_COM).read()
            } catch (_: Exception) {
                passportService.doBAC(bacKey)
            }
        }

        // 1. Read DG1 (MRZ personal details)
        val dg1Stream = passportService.getInputStream(PassportService.EF_DG1)
        val dg1 = DG1File(dg1Stream)
        val mrz = dg1.mrzInfo

        val firstName = mrz.secondaryIdentifier.replace("<", " ").trim()
        val lastName = mrz.primaryIdentifier.replace("<", " ").trim()
        val personalNumFromMrz = mrz.personalNumber?.replace("<", "")?.trim()?.takeIf { it.isNotEmpty() }

        // 2. Read DG2 (Facial photograph)
        var faceBitmap: Bitmap? = null
        try {
            val dg2Stream = passportService.getInputStream(PassportService.EF_DG2)
            val dg2 = DG2File(dg2Stream)
            val allFaceInfos = dg2.faceInfos.flatMap { it.faceImageInfos }
            val firstFace = allFaceInfos.firstOrNull()
            if (firstFace != null) {
                val imageBytes = ByteArray(firstFace.imageLength)
                DataInputStream(firstFace.imageInputStream).use { it.readFully(imageBytes) }
                faceBitmap = decodeFaceImage(imageBytes)
            }
        } catch (_: Exception) {
            // DG2 optional fallback if unreadable
        }

        // 3. Read DG11 (Additional personal details, if present on the card)
        var fullNameLocal: String? = null
        var placeOfBirth: String? = null
        var address: String? = null
        var personalNumberDg11: String? = null
        try {
            val dg11Stream = passportService.getInputStream(PassportService.EF_DG11)
            val dg11 = DG11File(dg11Stream)
            fullNameLocal = dg11.nameOfHolder?.replace("<", " ")?.trim()?.takeIf { it.isNotEmpty() }
            placeOfBirth = dg11.placeOfBirth?.joinToString(", ")?.trim()?.takeIf { it.isNotEmpty() }
            address = dg11.permanentAddress?.joinToString(", ")?.trim()?.takeIf { it.isNotEmpty() }
            personalNumberDg11 = dg11.personalNumber?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            // DG11 is not always present on all biometric ID cards
        }

        passportService.close()
        cardService.close()

        return BiometricCardData(
            documentNumber = mrz.documentNumber.replace("<", "").trim(),
            firstName = firstName,
            lastName = lastName,
            fullNameArabicOrLocal = fullNameLocal,
            dateOfBirth = formatMrzDate(mrz.dateOfBirth),
            dateOfExpiry = formatMrzDate(mrz.dateOfExpiry),
            gender = mrz.gender.toString(),
            nationality = mrz.nationality,
            issuingState = mrz.issuingState,
            personalNumber = personalNumberDg11 ?: personalNumFromMrz,
            placeOfBirth = placeOfBirth,
            address = address,
            faceImage = faceBitmap
        )
    }

    private fun decodeFaceImage(bytes: ByteArray): Bitmap? {
        // Try standard JPEG/PNG first
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { return it }
        // Fallback to JPEG2000 (.jp2) used by most ICAO 9303 eID cards
        return try {
            JP2Decoder(ByteArrayInputStream(bytes)).decode()
        } catch (_: Exception) {
            null
        }
    }

    private fun formatMrzDate(yymmdd: String): String {
        val clean = yymmdd.trim()
        if (clean.length != 6) return clean
        val yy = clean.substring(0, 2)
        val mm = clean.substring(2, 4)
        val dd = clean.substring(4, 6)
        return "$dd/$mm/$yy"
    }
}
