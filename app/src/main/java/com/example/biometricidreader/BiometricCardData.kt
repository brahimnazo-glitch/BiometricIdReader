package com.example.biometricidreader

import android.graphics.Bitmap

data class BiometricCardData(
    val documentNumber: String,
    val firstName: String,
    val lastName: String,
    val fullNameArabicOrLocal: String?,
    val dateOfBirth: String,
    val dateOfExpiry: String,
    val gender: String,
    val nationality: String,
    val issuingState: String,
    val personalNumber: String?,
    val placeOfBirth: String?,
    val address: String?,
    val faceImage: Bitmap?
)
