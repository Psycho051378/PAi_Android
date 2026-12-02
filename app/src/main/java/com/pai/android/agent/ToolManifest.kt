package com.pai.android.agent

/**
 * Формальное описание всех доступных инструментов для AI промпта.
 * Предотвращает галлюцинации — AI читает exact команды перед использованием.
 */
class ToolManifest(
    private val toolRegistry: ToolRegistry,
    private val skillRegistry: SkillRegistry
) {
    /**
     * Возвращает структурированный манифест инструментов для вставки в промпт.
     * AI должен использовать ТОЛЬКО команды из этого списка.
     */
    fun generateManifest(): String {
        return """
===== ДОСТУПНЫЕ ИНСТРУМЕНТЫ =====
Используй ТОЛЬКО команды из этого списка. НЕ придумывай свои названия команд.

${buildFileSystemCommands()}

${buildMemoryCommands()}

${buildDocumentAnalysisCommands()}

${buildAppLaunchCommands()}
===============================
        """.trimIndent()
    }

    private fun buildFileSystemCommands(): String = """
📁 ФАЙЛОВАЯ СИСТЕМА (file_system):
  Команды (ТОЛЬКО эти):
  - create_folder  → создать папку. Параметры: path (путь к папке)
  - write_file     → создать/перезаписать файл. Параметры: path (путь), content (содержимое)
  - append_file    → добавить в конец файла. Параметры: path, content
  - read_file      → прочитать файл. Параметры: path (путь к файлу)
  - list_files     → список файлов в папке. Параметры: path, recursive (true/false)
  - delete         → удалить файл. Параметры: path (точный путь), recursive (true/false)
  - move           → переместить файл. Параметры: source (откуда), target (куда)
  - rename         → переименовать файл. Параметры: path (путь), name (новое имя)
  - copy           → скопировать файл. Параметры: source (откуда), target (куда)
  - get_file_info  → информация о файле. Параметры: path
  - edit_file      → редактировать файл. Параметры: path, instruction/ content
  
  ВАЖНО:
  - write_file АВТОМАТИЧЕСКИ создаёт родительские папки
  - delete с recursive=true удаляет все файлы с совпадающим именем
  - delete НЕ поддерживает wildcard'ы (*) — передавай точное имя
  - move = read + write + delete исходника (не вызывай их отдельно)
""".trimIndent()

    private fun buildMemoryCommands(): String = """
🧠 ПАМЯТЬ (memory):
  Команды (ТОЛЬКО эти):
  - save_fact      → сохранить факт. Параметры: key (ключ), value (значение), category (категория)
  - search_facts   → поиск фактов. Параметры: query (запрос); для «что ты знаешь обо мне» — без сужения
  - get_fact       → получить факт. Параметры: category, key
  - update_fact    → исправить факт. Параметры: id или category+key, value или new_key
  - delete_fact    → удалить факт. Параметры: id или category+key (требует подтверждения)

  Пример:
  save_fact(key="любимый_цвет", value="синий", category="preferences")
  update_fact(category="personal_info", key="wife_name", value="Анна")
""".trimIndent()

    private fun buildDocumentAnalysisCommands(): String = """
📄 АНАЛИЗ ДОКУМЕНТОВ (document_analysis):
  Команды (ТОЛЬКО эти):
  - analyze_file   → анализ одного файла. Параметры: path
  - analyze_folder → анализ папки. Параметры: path
  
  ВАЖНО: для простого чтения содержимого используй file_system/read_file, не document_analysis
""".trimIndent()

    private fun buildAppLaunchCommands(): String = """
📱 ПРИЛОЖЕНИЯ (app_launch):
  Команды (ТОЛЬКО эти):
  - launch     → открыть приложение. Параметры: app_name или package_name
  - list       → список установленных приложений. Параметры: limit (необязательно)
  - search     → найти приложение. Параметры: query, limit
  - info       → информация о приложении. Параметры: app_name или package_name
  - settings   → системные настройки приложения (там же Force stop / Clear data)
  - uninstall  → открыть системное подтверждение удаления. Параметры: app_name/package_name
  - store      → страница приложения в магазине

  Системные ограничения:
  - удаление подтверждается только в системном диалоге Android;
  - force stop и очистку данных агент не выполняет молча — открывает настройки приложения.
""".trimIndent()
}
