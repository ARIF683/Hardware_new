package com.example.data.model

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@Entity(tableName = "baki_captures")
@JsonClass(generateAdapter = true)
data class BakiCapture(
    @PrimaryKey
    @ColumnInfo(name = "id")
    @Json(name = "id")
    val id: Long,

    @ColumnInfo(name = "local_entry_id")
    @Json(name = "local_entry_id")
    val localEntryId: Long? = null,

    @ColumnInfo(name = "image_url")
    @Json(name = "image_url")
    val imageUrl: String,

    @ColumnInfo(name = "cloudinary_public_id")
    @Json(name = "cloudinary_public_id")
    val cloudinaryPublicId: String? = null,

    @ColumnInfo(name = "customer_name")
    @Json(name = "customer_name")
    val customerName: String = "Customer",

    @ColumnInfo(name = "amount_rupees")
    @Json(name = "amount_rupees")
    val amountRupees: Int = 0,

    @ColumnInfo(name = "note")
    @Json(name = "note")
    val note: String = "",

    @ColumnInfo(name = "is_settled")
    @Json(name = "is_settled")
    val isSettled: Boolean = false,

    @ColumnInfo(name = "created_at")
    @Json(name = "created_at")
    val createdAt: String = "",

    @ColumnInfo(name = "settled_at")
    @Json(name = "settled_at")
    val settledAt: String? = null
)
