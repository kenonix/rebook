package com.rebook.app.data.parser

import com.rebook.app.data.local.entity.BookEntity
import com.rebook.app.data.local.entity.ChapterEntity
import com.rebook.app.domain.model.BookFormat

object SampleBooksProvider {

    data class SeedBook(
        val book: BookEntity,
        val chapters: List<ChapterEntity>
    )

    fun createSeedBooks(): List<SeedBook> {
        val now = System.currentTimeMillis()
        val hour = 3_600_000L

        val book1Chapters = listOf(
            ChapterEntity(
                bookId = 0,
                chapterIndex = 0,
                title = "01. 조용한 인터페이스의 미학",
                content = """
                    좋은 도구는 사용자가 도구의 존재를 잊게 만든다. 책을 읽을 때 종이의 질감이나 제본의 방식은 분명 경험에 영향을 주지만, 결국 독자의 시선이 머무는 곳은 문장과 생각의 흐름이다.

                    디지털 시대의 독서 앱들은 종종 지나치게 많은 장식과 화려한 애니메이션으로 독자의 집중을 분산시킨다. 반대로 밀도 있고 정돈된 인터페이스는 필요한 상태만 정확하게 보여주고, 나머지는 조용히 물러난다.

                    미니멀하고 정돈된 디자인 철학은 바로 이 지점에서 빛난다. 과장된 색채 대신 명도 대비와 타이포그래피의 무게로 위계를 만들고, 1px의 선명한 경계선으로 정보의 구조를 드러낸다.

                    독자가 지금 알아야 할 사실은 단순하다. 몇 퍼센트 읽었는지, 남은 시간은 얼마나 되는지, 그리고 지금 펼친 문장이 어떤 맥락 속에 놓여 있는지. 설명하는 문장 대신 상태를 보여주는 지표가 훨씬 명확하다.
                """.trimIndent(),
                wordCount = 118
            ),
            ChapterEntity(
                bookId = 0,
                chapterIndex = 1,
                title = "02. 점진적 공개와 집중의 기술",
                content = """
                    모든 기능을 첫 화면에 늘어놓는 것은 배려가 아니라 소음이다. 독서를 시작하는 순간 필요한 것은 오직 본문이며, 글꼴 크기나 줄 간격, TTS 낭독, 자동 스크롤 같은 도구는 손끝의 한 번의 탭으로 열리면 충분하다.

                    점진적 공개(Progressive Disclosure)는 초보자에게는 단순함을, 숙련된 독자에게는 깊은 제어력을 동시에 제공한다. 자주 쓰는 설정은 상단에 배치하고, 세부 여백이나 바이오닉 리딩, 포커스 모드 같은 고급 옵션은 정돈된 시트 안에 정리한다.

                    또한 커맨드 팔레트(⌘K)처럼 빠른 탐색 수단을 제공하면, 수십 권의 서재와 수백 개의 하이라이트 사이를 단 몇 번의 입력으로 오갈 수 있다. 탐색의 마찰이 줄어들수록 독서는 일상의 자연스러운 습관이 된다.
                """.trimIndent(),
                wordCount = 102
            ),
            ChapterEntity(
                bookId = 0,
                chapterIndex = 2,
                title = "03. 밑줄과 메모가 지식이 되는 순간",
                content = """
                    읽기만 하고 기록하지 않은 문장은 모래 위의 발자국처럼 빠르게 흐려진다. 마음에 남는 문단을 길게 눌러 하이라이트하고 짧은 생각을 덧붙이는 행위는 수동적인 독서를 능동적인 대화로 바꾼다.

                    중요한 것은 기록의 부담을 없애는 것이다. 별도의 노트를 열지 않고도 문단 위에서 바로 색상을 고르고 메모를 남길 수 있어야 하며, 나중에 모든 책의 메모를 한곳에서 모아 마크다운으로 내보낼 수 있어야 한다.

                    이렇게 축적된 문장들은 시간이 지날수록 나만의 지식 그래프가 된다. 오늘 읽은 한 문장이 몇 달 뒤 전혀 다른 문제를 푸는 열쇠가 되기도 한다.
                """.trimIndent(),
                wordCount = 96
            )
        )

        val book2Chapters = listOf(
            ChapterEntity(
                bookId = 0,
                chapterIndex = 0,
                title = "Chapter 1. The Architecture of Focus",
                content = """
                    Deep reading is an act of deliberate stillness in an economy engineered for interruption. Every notification, badge, and sliding banner competes for the same narrow corridor of working memory required to hold a complex argument together.

                    When we design software for readers, our primary metric should not be engagement or time-in-menu. It should be cognitive quiet. A reader should open a book and immediately feel the room settle.

                    High-density, structured layouts borrowed from modern developer workspaces—crisp hairline borders, monospace telemetry, muted neutral surfaces—paradoxically create more calm than playful consumer themes. Nothing shouts; every control states its status plainly.
                """.trimIndent(),
                wordCount = 104
            ),
            ChapterEntity(
                bookId = 0,
                chapterIndex = 1,
                title = "Chapter 2. Rhythm, Margin, and Measure",
                content = """
                    Typographers have known for centuries that the eye tires quickly when lines grow too long or too tight. A comfortable measure of fifty-five to seventy-five characters per line, paired with generous leading, allows the eye to jump smoothly from the end of one line to the start of the next.

                    Digital typography adds a new superpower: personal adaptation. Whether you prefer warm sepia paper late at night, high-contrast E-Ink monochrome in bright sunlight, or OLED obsidian in a dark room, the page should conform to your environment without friction.

                    Try enabling Bionic Reading or Focus Mode from the Typography sheet to experience how subtle visual anchors can accelerate scanning while preserving comprehension.
                """.trimIndent(),
                wordCount = 112
            )
        )

        val book3Chapters = listOf(
            ChapterEntity(
                bookId = 0,
                chapterIndex = 0,
                title = "프롤로그 — 새벽 두 시의 서재",
                content = """
                    비가 유리창을 가볍게 두드리는 새벽 두 시, 도시의 소음이 잦아든 뒤에야 비로소 들리는 소리들이 있다. 오래된 책장을 넘기는 소리, 따뜻한 차가 식어가는 소리, 그리고 머릿속에서 천천히 문장이 정리되는 소리.

                    우리는 하루에도 수천 개의 짧은 문장을 스치듯 지나치지만, 정작 호흡을 길게 가져가며 한 편의 이야기를 끝까지 따라가는 시간은 점점 귀해지고 있다.

                    이 짧은 에세이집은 이동 중인 지하철에서, 잠들기 전 침대 맡에서, 혹은 주말 오후의 카페에서 가볍게 펼쳐 읽을 수 있도록 쓰였다. 취침 타이머와 음성 낭독(TTS)을 켜고 눈을 감은 채 들어도 좋다.
                """.trimIndent(),
                wordCount = 97
            ),
            ChapterEntity(
                bookId = 0,
                chapterIndex = 1,
                title = "1장. 기록하는 산책자",
                content = """
                    익숙한 동네를 걸을 때도 작은 메모장을 들고 나가면 풍경이 달라진다. 무심코 지나치던 간판의 서체, 가로수 아래 고인 빗물의 반사, 빵집에서 흘러나오는 고소한 냄새가 모두 문장의 재료가 된다.

                    독서 역시 산책과 닮았다. 목적지에 빨리 도착하는 것보다 길 위의 풍경을 얼마나 선명하게 기억하느냐가 더 중요하다. 속도를 늦추고 마음에 드는 문장 앞에서 잠시 멈춰 서 보자.
                """.trimIndent(),
                wordCount = 64
            )
        )

        return listOf(
            SeedBook(
                book = BookEntity(
                    title = "고요한 도구의 미학",
                    author = "김서연",
                    format = BookFormat.EPUB.name,
                    collection = "Design",
                    folderPath = "Samples/Design",
                    accentHex = 0xFF18181B,
                    totalChapters = book1Chapters.size,
                    totalWords = book1Chapters.sumOf { it.wordCount },
                    fileSizeBytes = 428_000L,
                    currentChapterIndex = 0,
                    currentParagraphIndex = 1,
                    progress = 0.28f,
                    isFavorite = true,
                    isCompleted = false,
                    addedAt = now - 72 * hour,
                    lastReadAt = now - 2 * hour,
                    sourceUri = null
                ),
                chapters = book1Chapters
            ),
            SeedBook(
                book = BookEntity(
                    title = "The Craft of Deep Reading",
                    author = "Elena Vance",
                    format = BookFormat.EPUB.name,
                    collection = "Essays",
                    folderPath = "Samples/Essays",
                    accentHex = 0xFF0F766E,
                    totalChapters = book2Chapters.size,
                    totalWords = book2Chapters.sumOf { it.wordCount },
                    fileSizeBytes = 612_000L,
                    currentChapterIndex = 1,
                    currentParagraphIndex = 0,
                    progress = 0.62f,
                    isFavorite = false,
                    isCompleted = false,
                    addedAt = now - 120 * hour,
                    lastReadAt = now - 14 * hour,
                    sourceUri = null
                ),
                chapters = book2Chapters
            ),
            SeedBook(
                book = BookEntity(
                    title = "새벽 두 시의 산책자",
                    author = "박준호",
                    format = BookFormat.MD.name,
                    collection = "Literature",
                    folderPath = "Samples/Literature",
                    accentHex = 0xFF4338CA,
                    totalChapters = book3Chapters.size,
                    totalWords = book3Chapters.sumOf { it.wordCount },
                    fileSizeBytes = 194_000L,
                    currentChapterIndex = 0,
                    currentParagraphIndex = 0,
                    progress = 0.0f,
                    isFavorite = false,
                    isCompleted = false,
                    addedAt = now - 6 * hour,
                    lastReadAt = 0L,
                    sourceUri = null
                ),
                chapters = book3Chapters
            )
        )
    }
}
