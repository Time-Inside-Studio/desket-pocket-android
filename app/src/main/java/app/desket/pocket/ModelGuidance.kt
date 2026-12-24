package app.desket.pocket

import org.json.JSONObject

internal fun guidedAssistSettings(current: JSONObject, enabled: Boolean, selectedModel: String): JSONObject {
    val name = selectedModel.trim()
    require(name.length <= 500 && name.none { it == '\r' || it == '\n' || it == '\u0000' }) { "请检查对话辅助模型名称" }
    val next = JSONObject(current.toString())
    for (kind in listOf("title", "suggest")) {
        val option = next.optJSONObject(kind) ?: JSONObject()
        option.put("enabled", enabled).put("model", if (enabled) name else "")
        next.put(kind, option)
    }
    return next
}
