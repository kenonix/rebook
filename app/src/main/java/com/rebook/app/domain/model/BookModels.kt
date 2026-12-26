package com.rebook.app.domain.model

enum class BookFormat(val label: String) {
    EPUB("EPUB"),
    PDF("PDF"),
    TXT("TXT"),
    MD("MD")
}

enum class AnnotationType {
    BOOKMARK,
    HIGHLIGHT,
    UNDERLINE,
    NOTE,
    POST_IT,
    PDF_UNDERLINE,
    READING_LINE,
    NOTE_MEMO
}

enum class HighlightTone(
    val label: String,
    val hexLight: Long,
    val hexDark: Long,
    val underlineLight: Long,
    val underlineDark: Long
) {
    AMBER("Amber", 0x55F59E0B, 0x44F59E0B, 0xFFD97706, 0xFFFBBF24),
    MINT("Mint", 0x4D10B981, 0x3D10B981, 0xFF059669, 0xFF34D399),
    SKY("Sky", 0x4D3B82F6, 0x3D3B82F6, 0xFF2563EB, 0xFF60A5FA),
    ROSE("Rose", 0x4DF43F5E, 0x3DF43F5E, 0xFFE11D48, 0xFFFB7185),
    VIOLET("Violet", 0x4D8B5CF6, 0x3D8B5CF6, 0xFF7C3AED, 0xFFA78BFA),
    GRAY("Charcoal", 0x4064748B, 0x4094A3B8, 0xFF475569, 0xFFCBD5E1)
}

enum class LibraryFilter(val label: String) {
    ALL("All"),
    READING("Reading"),
    UNREAD("Unread"),
    COMPLETED("Completed"),
    FAVORITES("Favorites")
}

enum class LibrarySort(val label: String) {
    RECENT("Recently Read"),
    TITLE("Title"),
    AUTHOR("Author"),
    PROGRESS("Progress"),
    ADDED("Date Added")
}

enum class LibraryLayout(val label: String) {
    LIST("목록형"),
    GRID("격자형")
}

enum class ViewDensity(val label: String, val gridColumns: Int) {
    SMALL("작게", 4),
    MEDIUM("중간", 3),
    LARGE("크게", 2)
}

data class FolderNode(
    val name: String,
    val fullPath: String,
    val totalBooks: Int,
    val completedBooks: Int,
    val averageProgress: Float,
    val previewCoverPath: String? = null
)

data class Book(
    val id: Long = 0,
    val title: String,
    val author: String,
    val format: BookFormat,
    val collection: String = "Inbox",
    val folderPath: String = "",
    val coverPath: String? = null,
    val accentHex: Long = 0xFF18181B,
    val totalChapters: Int = 1,
    val totalWords: Int = 0,
    val fileSizeBytes: Long = 0,
    val currentChapterIndex: Int = 0,
    val currentParagraphIndex: Int = 0,
    val progress: Float = 0f,
    val isFavorite: Boolean = false,
    val isCompleted: Boolean = false,
    val isContentParsed: Boolean = true,
    val pageTurnDirectionOverride: PageTurnDirection? = null,
    val addedAt: Long = System.currentTimeMillis(),
    val lastReadAt: Long = 0L,
    val sourceUri: String? = null,
    val contentHash: String = "",
    val quickHash: String = ""
) {
    val estimatedMinutesLeft: Int
        get() {
            val remainingWords = (totalWords * (1f - progress.coerceIn(0f, 1f))).toInt()
            return (remainingWords / 220).coerceAtLeast(if (progress >= 0.99f) 0 else 1)
        }
}

data class Chapter(
    val id: Long = 0,
    val bookId: Long,
    val index: Int,
    val title: String,
    val content: String,
    val wordCount: Int,
    val depth: Int = 0
) {
    val paragraphs: List<String> by lazy {
        val primary = content
            .replace("\r\n", "\n")
            .split(Regex("\\n\\s*\\n"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (primary.size <= 1 && content.contains('\n')) {
            content
                .replace("\r\n", "\n")
                .split('\n')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        } else {
            primary
        }
    }
}

data class BookAnnotation(
    val id: Long = 0,
    val bookId: Long,
    val bookTitle: String = "",
    val chapterIndex: Int,
    val chapterTitle: String,
    val paragraphIndex: Int,
    val type: AnnotationType,
    val excerpt: String,
    val note: String = "",
    val tone: HighlightTone = HighlightTone.AMBER,
    val createdAt: Long = System.currentTimeMillis()
)

data class ReadingSession(
    val id: Long = 0,
    val bookId: Long,
    val bookTitle: String,
    val startedAt: Long,
    val durationSeconds: Int,
    val pagesTurned: Int
)

data class SearchHit(
    val chapterIndex: Int,
    val chapterTitle: String,
    val paragraphIndex: Int,
    val snippet: String
)
