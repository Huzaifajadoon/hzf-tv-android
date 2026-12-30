package com.jadoonagency.studio

data class AiCommandDoc(val command: String, val desc: String, val category: String)

object JadoonAiParser {

    val CMD_DOCS = listOf(
        AiCommandDoc("add text \"TITLE\"", "Add text / caption overlay on timeline", "Create"),
        AiCommandDoc("captions \"Line 1 | Line 2\"", "Add timed multi-caption sequence from text", "Captions"),
        AiCommandDoc("auto captions", "Start native voice-to-text auto captions", "Captions"),
        AiCommandDoc("clip speed 0.5", "Set selected video/audio clip slow-mo (0.25–4x)", "Transform"),
        AiCommandDoc("scale 125", "Scale selected clip % (10–300)", "Transform"),
        AiCommandDoc("rotate 15", "Rotate selected clip degrees", "Transform"),
        AiCommandDoc("opacity 85", "Opacity % (0–100)", "Transform"),
        AiCommandDoc("flip h", "Flip horizontal", "Transform"),
        AiCommandDoc("flip v", "Flip vertical", "Transform"),
        AiCommandDoc("blend screen", "Set blend mode (normal/screen/multiply/overlay/darken/lighten)", "Transform"),
        AiCommandDoc("crop 10 10 5 5", "Crop Top Bottom Left Right %", "Crop & Mask"),
        AiCommandDoc("mask roundrect", "Apply mask (none/circle/roundrect/diamond)", "Crop & Mask"),
        AiCommandDoc("lut cinema", "Apply LUT (none/cinema/noir/moody/vivid/warm/cool)", "Color"),
        AiCommandDoc("bright 120", "Brightness % (20–200)", "Color"),
        AiCommandDoc("contrast 120", "Contrast % (20–200)", "Color"),
        AiCommandDoc("sat 135", "Saturation % (0–250)", "Color"),
        AiCommandDoc("text \"New\"", "Update selected text/caption", "Text"),
        AiCommandDoc("color #D6BCFF", "Set text color hex", "Text"),
        AiCommandDoc("size 32", "Set caption/text size", "Text"),
        AiCommandDoc("glow 20", "Set text glow radius", "Text"),
        AiCommandDoc("volume 120", "Set audio/video clip volume % (0–200)", "Audio"),
        AiCommandDoc("mute", "Toggle clip mute", "Audio"),
        AiCommandDoc("split", "Split selected clip at playhead", "Timeline"),
        AiCommandDoc("delete left", "Trim left of playhead", "Timeline"),
        AiCommandDoc("delete right", "Trim right of playhead", "Timeline"),
        AiCommandDoc("delete", "Delete selected clip", "Timeline"),
        AiCommandDoc("seek 2.5", "Jump playhead to seconds", "Timeline"),
        AiCommandDoc("keyframe", "Add keyframe at playhead", "Keyframes"),
        AiCommandDoc("keyframe clear", "Clear all keyframes on selected clip", "Keyframes"),
        AiCommandDoc("easing smooth", "Set easing preset (linear/ease/ease-in/ease-out/ease-in-out/smooth/snappy/overshoot/spring)", "Keyframes"),
        AiCommandDoc("curve 0.22 1 0.36 1", "Set custom cubic-bezier curve (x1 y1 x2 y2)", "Keyframes"),
        AiCommandDoc("undo", "Undo last edit", "Timeline"),
        AiCommandDoc("redo", "Redo undone edit", "Timeline"),
        AiCommandDoc("export mp4", "Export hardware MP4 video", "Export"),
        AiCommandDoc("export srt", "Export timed .SRT subtitles to Downloads", "Export")
    )

    private val colorMap = mapOf(
        "white" to "#FFFFFF", "black" to "#000000", "red" to "#EF4444",
        "blue" to "#3B82F6", "green" to "#22C55E", "yellow" to "#FACC15",
        "gold" to "#FBBF24", "purple" to "#A855F7", "pink" to "#EC4899",
        "cyan" to "#06B6D4", "orange" to "#F97316", "lavender" to "#D6BCFF"
    )

    /** Expands pasted fenced code blocks, numbered lines, OR plain English into raw Jadoon commands. */
    fun expandInput(raw: String): Pair<List<String>, List<String>> {
        val cleaned = raw
            .replace(Regex("```[a-zA-Z0-9_-]*\\r?\\n?"), "")
            .replace("```", "")
        val lines = cleaned.split(Regex("[\\r\\n;]+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("//") }
            .map { it.replace(Regex("^\\d+[.)]\\s+"), "").replace(Regex("^[-*•]\\s+"), "").trim() }
            .filter { it.isNotEmpty() }

        val out = mutableListOf<String>()
        val notes = mutableListOf<String>()

        for (ln in lines) {
            if (isDirectCommand(ln)) {
                out.add(ln)
            } else {
                val clauses = ln.split(Regex("\\bthen\\b|\\band\\s+then\\b|,\\s+(?=(?:add|make|set|put|change|turn|rotate|move|scale|crop|fade|cut|split|delete|trim|export|mute|flip|zoom|glow|with|in|apply|use|smooth|ease|run|start|generate)\\b)", RegexOption.IGNORE_CASE))
                val converted = clauses.flatMap { parseNaturalClause(it) }.distinct()
                if (converted.isNotEmpty()) {
                    out.addAll(converted)
                    notes.add("\"$ln\" → ${converted.joinToString("; ")}")
                } else {
                    out.add(ln)
                }
            }
        }
        return out to notes
    }

    private fun isDirectCommand(s: String): Boolean {
        val l = s.lowercase()
        val exactPrefixes = listOf(
            "add text ", "captions ", "clip speed ", "scale ", "rotate ", "opacity ",
            "blend ", "crop ", "mask ", "lut ", "bright ", "contrast ", "sat ",
            "text ", "color ", "size ", "glow ", "volume ", "seek ", "easing ", "curve "
        )
        val exactWords = setOf("auto captions", "flip h", "flip v", "mute", "split", "delete left", "delete right", "delete", "keyframe", "keyframe clear", "undo", "redo", "export mp4", "export srt")
        return exactWords.contains(l) || exactPrefixes.any { l.startsWith(it) }
    }

    private fun parseNaturalClause(clause: String): List<String> {
        val t = clause.trim().trimEnd('.', '!', '?')
        val l = t.lowercase()
        val cmds = mutableListOf<String>()

        val txtMatch = Regex("(?:add|create|put|write|make)\\s+(?:a\\s+)?(?:bold\\s+|big\\s+|glowing\\s+)*(?:text|title|caption|overlay)\\s+(?:saying|reading|titled|with\\s+text|:)\\s*(?:\"([^\"]+)\"|'([^']+)'|([^,.;]+))", RegexOption.IGNORE_CASE).find(t)
        if (txtMatch != null) {
            val txt = (txtMatch.groupValues[1].ifEmpty { txtMatch.groupValues[2] }.ifEmpty { txtMatch.groupValues[3] }).trim()
            if (txt.isNotEmpty()) cmds.add("add text \"$txt\"")
        }

        if (Regex("\\b(auto\\s*captions?|voice\\s*captions?|listen\\s*(?:and|to)?\\s*caption|transcribe)\\b").containsMatchIn(l)) {
            cmds.add("auto captions")
        }

        val speedMatch = Regex("\\bclip\\s*speed\\s*(?:to|at)?\\s*([\\d.]+)").find(l)
        if (speedMatch != null) cmds.add("clip speed ${speedMatch.groupValues[1]}")
        else if (Regex("\\b(slow\\s*mo|slow\\s*motion|slower|slow\\s*down)\\b").containsMatchIn(l)) cmds.add("clip speed 0.5")
        else if (Regex("\\b(faster|speed\\s*up)\\b").containsMatchIn(l)) cmds.add("clip speed 1.5")

        val scaleMatch = Regex("\\b(?:scale|zoom|resize)\\s+(?:(?:it|this|to|by)\\s+)*(\\d{2,3})\\s*%?").find(l)
        if (scaleMatch != null) cmds.add("scale ${scaleMatch.groupValues[1]}")
        else if (Regex("\\b(bigger|larger)\\b").containsMatchIn(l)) cmds.add("scale 125")
        else if (Regex("\\b(smaller|shrink)\\b").containsMatchIn(l)) cmds.add("scale 80")

        Regex("\\brotate\\s*(?:to|by)?\\s*(-?\\d+)").find(l)?.let { cmds.add("rotate ${it.groupValues[1]}") }
        Regex("\\bopacity\\s*(?:to|at)?\\s*(\\d{1,3})").find(l)?.let { cmds.add("opacity ${it.groupValues[1]}") }
        if (Regex("\\bflip\\s+(?:horizontally|h|mirror)\\b").containsMatchIn(l)) cmds.add("flip h")
        if (Regex("\\bflip\\s+(?:vertically|v)\\b").containsMatchIn(l)) cmds.add("flip v")

        Regex("\\bblend\\s+(normal|screen|multiply|overlay|darken|lighten)\\b").find(l)?.let { cmds.add("blend ${it.groupValues[1]}") }
        Regex("\\bmask\\s+(none|circle|roundrect|diamond)\\b").find(l)?.let { cmds.add("mask ${it.groupValues[1]}") }
        Regex("\\bcrop\\s+(\\d{1,2})\\s*%?\\b").find(l)?.let { val v = it.groupValues[1]; cmds.add("crop $v $v $v $v") }

        when {
            l.contains("remove lut") || l.contains("reset lut") || l.contains("no lut") || l.contains("lut none") -> cmds.add("lut none")
            l.contains("noir") || l.contains("black and white") -> cmds.add("lut noir")
            l.contains("cinema") || l.contains("cinematic") -> cmds.add("lut cinema")
            l.contains("moody") -> cmds.add("lut moody")
            l.contains("vivid") -> cmds.add("lut vivid")
            l.contains("warm") -> cmds.add("lut warm")
            l.contains("cool") -> cmds.add("lut cool")
        }
        Regex("\\bbright(?:ness)?\\s*(?:to)?\\s*(\\d{2,3})").find(l)?.let { cmds.add("bright ${it.groupValues[1]}") }
            ?: if (l.contains("brighter")) cmds.add("bright 125") else Unit
        if (l.contains("darker")) cmds.add("bright 80")
        if (l.contains("more contrast") || l.contains("punchier")) cmds.add("contrast 125")
        if (l.contains("vivid") || l.contains("more saturated")) cmds.add("sat 135")

        val hexMatch = Regex("#[0-9a-fA-F]{6}").find(t)
        if (hexMatch != null && l.contains("color")) cmds.add("color ${hexMatch.value}")
        else if (l.contains("color") || cmds.any { it.startsWith("add text") }) {
            colorMap.entries.firstOrNull { Regex("\\b${it.key}\\b").containsMatchIn(l) }?.let {
                cmds.add("color ${it.value}")
            }
        }
        if (Regex("\\bglow\\b").containsMatchIn(l) && !l.contains("no glow")) cmds.add("glow 22")

        Regex("\\bvolume\\s*(?:to|at)?\\s*(\\d{1,3})").find(l)?.let { cmds.add("volume ${it.groupValues[1]}") }
            ?: if (l.contains("louder")) cmds.add("volume 150") else Unit
        if (l.contains("quieter")) cmds.add("volume 40")
        if (Regex("\\b(un)?mute\\b").containsMatchIn(l)) cmds.add("mute")

        if (Regex("\\b(delete|trim|cut)\\s+(?:the\\s+)?left\\b").containsMatchIn(l)) cmds.add("delete left")
        else if (Regex("\\b(delete|trim|cut)\\s+(?:the\\s+)?right\\b").containsMatchIn(l)) cmds.add("delete right")
        else if (Regex("\\b(split|cut)\\s*(?:here|clip|video)?\\b").containsMatchIn(l)) cmds.add("split")
        if (Regex("\\bdelete\\s+(?:this|the)?\\s*clip\\b").containsMatchIn(l)) cmds.add("delete")
        if (l.contains("undo")) cmds.add("undo")
        if (l.contains("redo")) cmds.add("redo")
        if (l.contains("clear keyframe")) cmds.add("keyframe clear")
        else if (l.contains("add keyframe")) cmds.add("keyframe")
        Regex("\\beas(?:ing|e)\\s+(linear|ease-in-out|ease-in|ease-out|ease|smooth|snappy|overshoot|spring)\\b").find(l)?.let {
            cmds.add("easing ${it.groupValues[1]}")
        } ?: if (Regex("\\b(smoothen|smooth\\s+keyframes?|smooth\\s+motion)\\b").containsMatchIn(l)) {
            cmds.add("easing smooth")
        } else Unit
        if (Regex("\\bexport\\b.*\\bsrt\\b|\\bsave\\s+(?:subtitles|captions|srt)\\b").containsMatchIn(l)) cmds.add("export srt")
        if (Regex("\\bexport\\b.*\\bmp4\\b|\\bsave\\s+video\\b").containsMatchIn(l)) cmds.add("export mp4")
        return cmds
    }
}
