package com.xhmood.filemanager.data
import androidx.room.Entity
import androidx.room.PrimaryKey
@Entity(tableName="bookmarks") data class BookmarkEntity(@PrimaryKey val path:String,val title:String)
