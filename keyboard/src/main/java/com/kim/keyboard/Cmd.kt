package com.kim.keyboard

/** 입력창에 "보낼 글 //명령" 으로 AI 에게 시키기 */
object Cmd {
    /** (보낼 글, 명령). 명령이 아직 비어 있을 수도 있음. 주소(https://)의 // 는 명령이 아님 */
    fun parse(text: String): Pair<String, String>? {
        var i = text.lastIndexOf("//")
        while (i >= 0) {
            if (i == 0 || text[i - 1] != ':') return text.substring(0, i).trim() to text.substring(i + 2).trim()
            i = text.lastIndexOf("//", i - 1)
        }
        return null
    }
}
