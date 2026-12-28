package com.xhmood.filemanager.data
import androidx.room.*
import kotlinx.coroutines.flow.Flow
@Dao interface BookmarkDao {
 @Query("SELECT * FROM bookmarks ORDER BY title") fun observeAll():Flow<List<BookmarkEntity>>
 @Insert(onConflict=OnConflictStrategy.REPLACE) suspend fun save(bookmark:BookmarkEntity)
 @Query("DELETE FROM bookmarks WHERE path=:path") suspend fun remove(path:String)
}
