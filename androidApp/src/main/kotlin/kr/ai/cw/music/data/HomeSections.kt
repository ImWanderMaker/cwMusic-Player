package kr.ai.cw.music.data

import androidx.annotation.StringRes
import kr.ai.cw.music.R
import kr.ai.cw.music.shared.model.AlbumListType

/**
 * Home sections (spec section 5 / UI-02, settings category 10):
 * each section can be shown/hidden and reordered in settings.
 * The order here is the default order.
 */
enum class HomeSection(
    /** Korean title; UI should prefer [titleRes] (spec section 1). */
    val title: String,
    @StringRes val titleRes: Int,
    val albumListType: AlbumListType,
) {
    NEWEST("최근 추가", R.string.home_section_newest, AlbumListType.NEWEST),
    RECENT("최근 재생", R.string.home_section_recent, AlbumListType.RECENT),
    FREQUENT("최다 재생", R.string.home_section_frequent, AlbumListType.FREQUENT),
    RANDOM("랜덤 추천", R.string.home_section_random, AlbumListType.RANDOM),
    STARRED("즐겨찾기 앨범", R.string.home_section_starred, AlbumListType.STARRED),
}

/** One home section with its visibility, in display order. */
data class HomeSectionConfig(
    val section: HomeSection,
    val visible: Boolean = true,
)

fun defaultHomeSections(): List<HomeSectionConfig> =
    HomeSection.entries.map { section ->
        // The four phase-2 sections are on by default; the starred
        // section is opt-in from settings.
        HomeSectionConfig(section, visible = section != HomeSection.STARRED)
    }

/**
 * Serializes as `NEWEST:1,RECENT:0,...` in display order.
 * Unknown names are dropped on parse and sections missing from a
 * stored value (e.g. added in a later version) are appended
 * visible at the end, so an old setting never loses a section.
 */
fun serializeHomeSections(config: List<HomeSectionConfig>): String =
    config.joinToString(",") { entry ->
        entry.section.name + ":" + if (entry.visible) "1" else "0"
    }

fun parseHomeSections(raw: String?): List<HomeSectionConfig> {
    if (raw.isNullOrBlank()) return defaultHomeSections()
    val parsed = mutableListOf<HomeSectionConfig>()
    raw.split(",").forEach { part ->
        val pieces = part.trim().split(":")
        val section = try {
            HomeSection.valueOf(pieces[0])
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: IndexOutOfBoundsException) {
            null
        }
        if (section != null && parsed.none { it.section == section }) {
            parsed += HomeSectionConfig(
                section = section,
                visible = pieces.getOrNull(1) != "0",
            )
        }
    }
    HomeSection.entries.forEach { section ->
        if (parsed.none { it.section == section }) {
            parsed += HomeSectionConfig(
                section,
                visible = section != HomeSection.STARRED,
            )
        }
    }
    return parsed
}
