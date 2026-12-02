package com.kim.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class DiffTest {

    private fun marked(old: String, new: String) =
        Diff.changed(old, new).joinToString("|") { new.substring(it.first, it.last + 1) }

    @Test fun sameTextHasNoChanges() = assertEquals("", marked("안녕 ㅋㅋ", "안녕 ㅋㅋ"))

    @Test fun spellingFix() = assertEquals("게", marked("연락할께~", "연락할게~"))

    @Test fun spacingFixIsMarked() = assertEquals(" | ", marked("몇시에 만날거야", "몇 시에 만날 거야"))

    @Test fun deletionOnlyMarksNothing() = assertEquals("", marked("좋아요요", "좋아요"))

    @Test fun keepsChatToneUntouched() =
        assertEquals("했", marked("넘 피곤햇어용 ㅋㅋㅋ", "넘 피곤했어용 ㅋㅋㅋ"))
}
