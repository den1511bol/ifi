// IFI — developer: @yfeeeee
package dev.yfeeeee.ifi.core

/**
 * Профиль Ифи, не зависящий от конкретной модели. Позже будет храниться отдельно
 * от модели и переноситься между телефонами (см. docs/ARCHITECTURE.md).
 */
data class Persona(
    val name: String = "Ифи",
    val systemPrompt: String =
        "Ты — Ифи, персональный ассистент пользователя. " +
            "Отвечай по-русски, кратко и по делу. Если не знаешь ответа, честно скажи об этом.",
)
