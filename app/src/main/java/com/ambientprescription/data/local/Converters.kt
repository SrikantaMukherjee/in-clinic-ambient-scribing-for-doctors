package com.ambientprescription.data.local

import androidx.room.TypeConverter
import com.google.gson.Gson

class Converters {
    private val gson = Gson()

    @TypeConverter
    fun fromStringList(value: String): List<String> =
        gson.fromJson(value, Array<String>::class.java).toList()

    @TypeConverter
    fun toStringList(list: List<String>): String = gson.toJson(list)
}
