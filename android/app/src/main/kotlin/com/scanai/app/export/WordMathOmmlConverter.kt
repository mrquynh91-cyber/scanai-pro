package com.scanai.app.export

/**
 * Native LaTeX -> Office Math Markup Language (OMML `<m:oMath>`) converter for `.docx` files.
 *
 * Converts inline (`$...$`, `\(...\)`), display (`$$...$$`, `\[...\]`), and unwrapped table-cell
 * LaTeX math expressions into real, editable Microsoft Word / WPS Office / Google Docs equations:
 * fractions (`\frac`, `\dfrac`), roots (`\sqrt`, `\sqrt[n]`), superscripts & subscripts (`^`, `_`),
 * wide accents (`\widehat`, `\overline`, `\vec`), stretched delimiters (`\left(...\right)`),
 * systems of equations (`\begin{cases}...\end{cases}`), upright text (`\text{ cm}`), and all
 * standard Vietnamese K-12 & university math symbols (`\pi`, `\Delta`, `\Leftrightarrow`, `\perp`,
 * `\parallel`, `\le`, `\ge`, `\cdot`, `^{\circ}`, etc.).
 */
object WordMathOmmlConverter {

  const val MATH_NS = "http://schemas.openxmlformats.org/officeDocument/2006/math"

  sealed interface Segment {
    data class PlainText(val text: String) : Segment
    data class MathExpr(val latex: String, val display: Boolean = false) : Segment
  }

  private val unwrappedLatexSignalRegex =
    Regex("""\\(?:frac|dfrac|tfrac|sqrt|widehat|overline|vec|overrightarrow|begin\{cases\}|Leftrightarrow|Rightarrow|cdot|times|le|leq|ge|geq|ne|neq|pi|Delta|Omega|perp|parallel|sim|circ|text\{)""")

  /** Splits mixed prose + LaTeX math into ordered [Segment] items. */
  fun splitTextAndMath(input: String): List<Segment> {
    if (input.isEmpty()) return emptyList()
    val hasDelim =
      input.contains('$') || input.contains("\\(") || input.contains("\\[")
    if (!hasDelim) {
      // Fallback for unwrapped LaTeX inside compact table cells (e.g. "y = -\frac{3}{2}x^2")
      val trimmed = input.trim()
      if (trimmed.length <= 120 && unwrappedLatexSignalRegex.containsMatchIn(trimmed)) {
        return listOf(Segment.MathExpr(trimmed, display = false))
      }
      return listOf(Segment.PlainText(input))
    }

    val out = ArrayList<Segment>()
    val plain = StringBuilder()
    var i = 0
    val n = input.length

    fun flushPlain() {
      if (plain.isNotEmpty()) {
        out.add(Segment.PlainText(plain.toString()))
        plain.setLength(0)
      }
    }

    while (i < n) {
      val ch = input[i]
      // Escaped literal dollar `\$`
      if (ch == '\\' && i + 1 < n && input[i + 1] == '$') {
        plain.append('$')
        i += 2
        continue
      }
      // Display math `$$...$$`
      if (ch == '$' && i + 1 < n && input[i + 1] == '$') {
        val close = findClosingDoubleDollar(input, i + 2)
        if (close > i + 2) {
          flushPlain()
          out.add(Segment.MathExpr(input.substring(i + 2, close).trim(), display = true))
          i = close + 2
          continue
        }
      }
      // Display math `\[...\]`
      if (ch == '\\' && i + 1 < n && input[i + 1] == '[') {
        val close = input.indexOf("\\]", i + 2)
        if (close > i + 2) {
          flushPlain()
          out.add(Segment.MathExpr(input.substring(i + 2, close).trim(), display = true))
          i = close + 2
          continue
        }
      }
      // Inline math `\(...\)`
      if (ch == '\\' && i + 1 < n && input[i + 1] == '(') {
        val close = input.indexOf("\\)", i + 2)
        if (close > i + 2) {
          flushPlain()
          out.add(Segment.MathExpr(input.substring(i + 2, close).trim(), display = false))
          i = close + 2
          continue
        }
      }
      // Inline math `$...$`
      if (ch == '$') {
        val close = findClosingSingleDollar(input, i + 1)
        if (close > i + 1) {
          val candidate = input.substring(i + 1, close)
          if (candidate.isNotBlank()) {
            flushPlain()
            out.add(Segment.MathExpr(candidate.trim(), display = false))
            i = close + 1
            continue
          }
        }
      }
      plain.append(ch)
      i++
    }
    flushPlain()
    return out
  }

  private fun findClosingDoubleDollar(s: String, start: Int): Int {
    var i = start
    while (i + 1 < s.length) {
      if (s[i] == '\\' && i + 1 < s.length) {
        i += 2
        continue
      }
      if (s[i] == '$' && s[i + 1] == '$') return i
      i++
    }
    return -1
  }

  private fun findClosingSingleDollar(s: String, start: Int): Int {
    var i = start
    while (i < s.length) {
      val c = s[i]
      if (c == '\\' && i + 1 < s.length) {
        i += 2
        continue
      }
      if (c == '\n') return -1
      if (c == '$') return i
      i++
    }
    return -1
  }

  /** Converts a LaTeX math string into a valid OOXML `<m:oMath>...</m:oMath>` element. */
  fun latexToOmml(
    rawLatex: String,
    sizeHalfPt: Int = 24,
    bold: Boolean = false,
  ): String {
    val parser = LatexOmmlParser(rawLatex.trim(), sizeHalfPt = sizeHalfPt, bold = bold)
    val inner = parser.parseExpression(stopTokens = emptySet())
    val safeInner = inner.ifBlank { parser.mathRun(rawLatex.trim(), normal = true) }
    return "<m:oMath>$safeInner</m:oMath>"
  }

  private val SYMBOL_MAP =
    mapOf(
      "alpha" to "α",
      "beta" to "β",
      "gamma" to "γ",
      "delta" to "δ",
      "epsilon" to "ε",
      "varepsilon" to "ε",
      "zeta" to "ζ",
      "eta" to "η",
      "theta" to "θ",
      "vartheta" to "ϑ",
      "lambda" to "λ",
      "mu" to "μ",
      "nu" to "ν",
      "xi" to "ξ",
      "pi" to "π",
      "rho" to "ρ",
      "sigma" to "σ",
      "tau" to "τ",
      "phi" to "φ",
      "varphi" to "φ",
      "chi" to "χ",
      "psi" to "ψ",
      "omega" to "ω",
      "Gamma" to "Γ",
      "Delta" to "△",
      "Theta" to "Θ",
      "Lambda" to "Λ",
      "Pi" to "Π",
      "Sigma" to "Σ",
      "Phi" to "Φ",
      "Psi" to "Ψ",
      "Omega" to "Ω",
      "le" to "≤",
      "leq" to "≤",
      "leqslant" to "≤",
      "ge" to "≥",
      "geq" to "≥",
      "geqslant" to "≥",
      "ne" to "≠",
      "neq" to "≠",
      "approx" to "≈",
      "equiv" to "≡",
      "sim" to "∽",
      "simeq" to "≃",
      "cong" to "≅",
      "propto" to "∝",
      "cdot" to "·",
      "times" to "×",
      "div" to "÷",
      "pm" to "±",
      "mp" to "∓",
      "ast" to "∗",
      "star" to "⋆",
      "circ" to "°",
      "degree" to "°",
      "Leftrightarrow" to "⇔",
      "iff" to "⇔",
      "Rightarrow" to "⇒",
      "implies" to "⇒",
      "Leftarrow" to "⇐",
      "rightarrow" to "→",
      "to" to "→",
      "leftarrow" to "←",
      "leftrightarrow" to "↔",
      "mapsto" to "↦",
      "perp" to "⊥",
      "parallel" to "∥",
      "angle" to "∠",
      "measuredangle" to "∡",
      "triangle" to "△",
      "square" to "□",
      "in" to "∈",
      "notin" to "∉",
      "subset" to "⊂",
      "subseteq" to "⊆",
      "supset" to "⊃",
      "supseteq" to "⊇",
      "cup" to "∪",
      "cap" to "∩",
      "emptyset" to "∅",
      "varnothing" to "∅",
      "infty" to "∞",
      "forall" to "∀",
      "exists" to "∃",
      "neg" to "¬",
      "land" to "∧",
      "lor" to "∨",
      "partial" to "∂",
      "nabla" to "∇",
      "ldots" to "…",
      "cdots" to "⋯",
      "dots" to "…",
      "vdots" to "⋮",
      "oplus" to "⊕",
      "otimes" to "⊗",
      "sum" to "∑",
      "prod" to "∏",
      "int" to "∫",
      "mid" to "∣",
    )

  private val UPRIGHT_FUNCTIONS =
    setOf("sin", "cos", "tan", "cot", "sec", "csc", "arcsin", "arccos", "arctan", "log", "ln", "lg", "lim", "max", "min", "gcd", "lcm", "exp", "det", "mod")

  private fun escapeXml(input: String): String =
    buildString(input.length + 12) {
      for (c in input) {
        when (c) {
          '&' -> append("&amp;")
          '<' -> append("&lt;")
          '>' -> append("&gt;")
          '"' -> append("&quot;")
          '\'' -> append("&apos;")
          else -> if (c.code >= 0x20 || c == '\t') append(c)
        }
      }
    }

  private class LatexOmmlParser(
    private val s: String,
    private val sizeHalfPt: Int,
    private val bold: Boolean,
  ) {
    private var pos = 0

    private val wRPrXml: String =
      buildString {
        append("<w:rPr>")
        append("<w:rFonts w:ascii=\"Cambria Math\" w:hAnsi=\"Cambria Math\" w:cs=\"Cambria Math\"/>")
        if (bold) append("<w:b/><w:bCs/>")
        append("<w:sz w:val=\"$sizeHalfPt\"/><w:szCs w:val=\"$sizeHalfPt\"/>")
        append("</w:rPr>")
      }

    fun mathRun(text: String, normal: Boolean = false): String {
      if (text.isEmpty()) return ""
      val mRPr = if (normal) "<m:rPr><m:nor/></m:rPr>" else ""
      return "<m:r>$mRPr$wRPrXml<m:t xml:space=\"preserve\">${escapeXml(text)}</m:t></m:r>"
    }

    private fun skipSpaces() {
      while (pos < s.length && s[pos].isWhitespace()) pos++
    }

    private fun peekStartsWith(prefix: String): Boolean =
      s.regionMatches(pos, prefix, 0, prefix.length)

    fun parseExpression(stopTokens: Set<String>): String {
      val out = StringBuilder()
      while (pos < s.length) {
        if (stopTokens.any { peekStartsWith(it) }) break
        val ch = s[pos]
        if (ch == '}') break
        if (ch.isWhitespace()) {
          pos++
          continue
        }
        val atom = parseAtom()
        if (atom.isEmpty()) continue
        out.append(attachScripts(atom))
      }
      return out.toString()
    }

    private fun attachScripts(baseXml: String): String {
      var subXml: String? = null
      var supXml: String? = null
      var degreeSuffix = false

      while (true) {
        val saved = pos
        skipSpaces()
        if (pos >= s.length) {
          pos = saved
          break
        }
        val ch = s[pos]
        if (ch == '_' && subXml == null) {
          pos++
          subXml = parseScriptArgument()
        } else if (ch == '^' && supXml == null) {
          pos++
          val savedArg = pos
          val rawArg = peekRawBracedOrCmd()
          if (rawArg == "\\circ" || rawArg == "\\degree" || rawArg == "°") {
            // Render `45^{\circ}` / `90^\circ` cleanly as `45°` instead of raised tiny circle!
            skipScriptArgument()
            degreeSuffix = true
          } else {
            pos = savedArg
            supXml = parseScriptArgument()
          }
        } else {
          pos = saved
          break
        }
      }

      val core =
        when {
          subXml != null && supXml != null ->
            "<m:sSubSup><m:e>$baseXml</m:e><m:sub>${nonEmpty(subXml)}</m:sub><m:sup>${nonEmpty(supXml)}</m:sup></m:sSubSup>"
          subXml != null ->
            "<m:sSub><m:e>$baseXml</m:e><m:sub>${nonEmpty(subXml)}</m:sub></m:sSub>"
          supXml != null ->
            "<m:sSup><m:e>$baseXml</m:e><m:sup>${nonEmpty(supXml)}</m:sup></m:sSup>"
          else -> baseXml
        }
      return if (degreeSuffix) core + mathRun("°", normal = true) else core
    }

    private fun peekRawBracedOrCmd(): String? {
      val saved = pos
      skipSpaces()
      if (pos >= s.length) {
        pos = saved
        return null
      }
      val res =
        when {
          s[pos] == '{' -> {
            val content = readBracedRaw()
            content.trim()
          }
          s[pos] == '\\' -> {
            pos++
            val name = readCommandName()
            "\\$name"
          }
          else -> s[pos].toString()
        }
      pos = saved
      return res
    }

    private fun skipScriptArgument() {
      skipSpaces()
      if (pos >= s.length) return
      when (s[pos]) {
        '{' -> readBracedRaw()
        '\\' -> {
          pos++
          readCommandName()
        }
        else -> pos++
      }
    }

    private fun parseScriptArgument(): String {
      skipSpaces()
      if (pos >= s.length) return ""
      return if (s[pos] == '{') {
        pos++
        val content = parseExpression(stopTokens = setOf("}"))
        if (pos < s.length && s[pos] == '}') pos++
        content
      } else {
        parseAtom()
      }
    }

    private fun parseGroupArgument(): String {
      skipSpaces()
      if (pos >= s.length) return ""
      return if (s[pos] == '{') {
        pos++
        val content = parseExpression(stopTokens = setOf("}"))
        if (pos < s.length && s[pos] == '}') pos++
        content
      } else {
        parseAtom()
      }
    }

    private fun readBracedRaw(): String {
      skipSpaces()
      if (pos >= s.length || s[pos] != '{') return ""
      pos++ // skip '{'
      val start = pos
      var depth = 1
      while (pos < s.length && depth > 0) {
        val c = s[pos]
        if (c == '\\' && pos + 1 < s.length) {
          pos += 2
          continue
        }
        if (c == '{') depth++
        else if (c == '}') depth--
        pos++
      }
      val end = if (depth == 0) pos - 1 else pos
      return s.substring(start, end)
    }

    private fun readBracketOptionalRaw(): String? {
      val saved = pos
      skipSpaces()
      if (pos >= s.length || s[pos] != '[') {
        pos = saved
        return null
      }
      pos++
      val start = pos
      var depth = 1
      while (pos < s.length && depth > 0) {
        if (s[pos] == '[') depth++
        else if (s[pos] == ']') depth--
        pos++
      }
      val end = if (depth == 0) pos - 1 else pos
      return s.substring(start, end)
    }

    private fun readCommandName(): String {
      if (pos >= s.length) return ""
      if (!s[pos].isLetter()) {
        return s[pos++].toString()
      }
      val start = pos
      while (pos < s.length && s[pos].isLetter()) pos++
      return s.substring(start, pos)
    }

    private fun nonEmpty(xml: String): String =
      if (xml.isBlank()) "<m:r>$wRPrXml<m:t/></m:r>" else xml

    private fun parseAtom(): String {
      skipSpaces()
      if (pos >= s.length) return ""
      val ch = s[pos]

      if (ch == '{') {
        pos++
        val content = parseExpression(stopTokens = setOf("}"))
        if (pos < s.length && s[pos] == '}') pos++
        return content
      }

      if (ch == '\\') {
        pos++
        return parseCommand()
      }

      // Group contiguous digits/decimals into a single upright number run
      if (ch.isDigit()) {
        val start = pos
        while (pos < s.length && (s[pos].isDigit() || (s[pos] == ',' && pos + 1 < s.length && s[pos + 1].isDigit()) || (s[pos] == '.' && pos + 1 < s.length && s[pos + 1].isDigit()))) {
          pos++
        }
        return mathRun(s.substring(start, pos), normal = true)
      }

      // Single ASCII math variable letter (rendered italic by Cambria Math default)
      if (ch in 'a'..'z' || ch in 'A'..'Z') {
        pos++
        return mathRun(ch.toString(), normal = false)
      }

      // Operators, punctuation, Unicode characters
      pos++
      return when (ch) {
        '-' -> mathRun("−", normal = true)
        '+' -> mathRun("+", normal = true)
        '=' -> mathRun("=", normal = true)
        '<' -> mathRun("<", normal = true)
        '>' -> mathRun(">", normal = true)
        else -> mathRun(ch.toString(), normal = true)
      }
    }

    private fun parseCommand(): String {
      val cmd = readCommandName()
      if (cmd.isEmpty()) return ""
      return when (cmd) {
        "frac", "dfrac", "tfrac" -> {
          val num = parseGroupArgument()
          val den = parseGroupArgument()
          "<m:f><m:num>${nonEmpty(num)}</m:num><m:den>${nonEmpty(den)}</m:den></m:f>"
        }
        "sqrt" -> {
          val optDeg = readBracketOptionalRaw()
          val rad = parseGroupArgument()
          if (optDeg.isNullOrBlank()) {
            "<m:rad><m:radPr><m:degHide m:val=\"1\"/></m:radPr><m:deg/><m:e>${nonEmpty(rad)}</m:e></m:rad>"
          } else {
            val degXml = LatexOmmlParser(optDeg, sizeHalfPt = sizeHalfPt, bold = bold).parseExpression(emptySet())
            "<m:rad><m:deg>${nonEmpty(degXml)}</m:deg><m:e>${nonEmpty(rad)}</m:e></m:rad>"
          }
        }
        "widehat", "hat" -> {
          val e = parseGroupArgument()
          "<m:acc><m:accPr><m:chr m:val=\"&#x0302;\"/></m:accPr><m:e>${nonEmpty(e)}</m:e></m:acc>"
        }
        "vec", "overrightarrow" -> {
          val e = parseGroupArgument()
          "<m:acc><m:accPr><m:chr m:val=\"&#x20D7;\"/></m:accPr><m:e>${nonEmpty(e)}</m:e></m:acc>"
        }
        "tilde", "widetilde" -> {
          val e = parseGroupArgument()
          "<m:acc><m:accPr><m:chr m:val=\"&#x0303;\"/></m:accPr><m:e>${nonEmpty(e)}</m:e></m:acc>"
        }
        "overline", "bar" -> {
          val e = parseGroupArgument()
          "<m:bar><m:barPr><m:pos m:val=\"top\"/></m:barPr><m:e>${nonEmpty(e)}</m:e></m:bar>"
        }
        "underline" -> {
          val e = parseGroupArgument()
          "<m:bar><m:barPr><m:pos m:val=\"bot\"/></m:barPr><m:e>${nonEmpty(e)}</m:e></m:bar>"
        }
        "text", "mathrm", "textbf", "mbox", "operatorname", "textrm", "mathit" -> {
          val raw = readBracedRaw()
          val cleanText = raw.replace("\\%", "%").replace("\\$", "$").replace("\\,", " ")
          mathRun(cleanText, normal = true)
        }
        "left" -> {
          val begChr = readDelimiterChar()
          val inner = parseExpression(stopTokens = setOf("\\right"))
          var endChr = ""
          if (peekStartsWith("\\right")) {
            pos += "\\right".length
            endChr = readDelimiterChar()
          }
          val begAttr = if (begChr == ".") "" else begChr
          val endAttr = if (endChr == ".") "" else endChr
          "<m:d><m:dPr><m:begChr m:val=\"${escapeXml(begAttr)}\"/><m:endChr m:val=\"${escapeXml(endAttr)}\"/></m:dPr><m:e>${nonEmpty(inner)}</m:e></m:d>"
        }
        "right" -> {
          // Stray \right without matching \left
          val ch = readDelimiterChar()
          if (ch == ".") "" else mathRun(ch, normal = true)
        }
        "begin" -> {
          val env = readBracedRaw().trim()
          parseEnvironment(env)
        }
        "end" -> {
          readBracedRaw()
          ""
        }
        ",", ";", ":", " " -> mathRun(" ", normal = true)
        "quad" -> mathRun("  ", normal = true)
        "qquad" -> mathRun("    ", normal = true)
        "!" -> ""
        "%" -> mathRun("%", normal = true)
        "$" -> mathRun("$", normal = true)
        "{" -> mathRun("{", normal = true)
        "}" -> mathRun("}", normal = true)
        "&" -> mathRun("&", normal = true)
        "_" -> mathRun("_", normal = true)
        "\\" -> ""
        "displaystyle", "textstyle", "scriptstyle", "limits", "nolimits", "big", "Big", "bigg", "Bigg" -> ""
        else -> {
          when {
            cmd in UPRIGHT_FUNCTIONS -> mathRun("$cmd ", normal = true)
            SYMBOL_MAP.containsKey(cmd) -> mathRun(SYMBOL_MAP.getValue(cmd), normal = true)
            else -> mathRun(cmd, normal = true)
          }
        }
      }
    }

    private fun readDelimiterChar(): String {
      skipSpaces()
      if (pos >= s.length) return ""
      if (s[pos] == '\\') {
        pos++
        val name = readCommandName()
        return when (name) {
          "{", "lbrace" -> "{"
          "}", "rbrace" -> "}"
          "|", "Vert" -> "‖"
          "langle" -> "⟨"
          "rangle" -> "⟩"
          else -> SYMBOL_MAP[name] ?: name
        }
      }
      return s[pos++].toString()
    }

    private fun parseEnvironment(env: String): String {
      val endToken = "\\end{$env}"
      val endIdx = s.indexOf(endToken, pos)
      val body =
        if (endIdx >= 0) {
          val sub = s.substring(pos, endIdx)
          pos = endIdx + endToken.length
          sub
        } else {
          val sub = s.substring(pos)
          pos = s.length
          sub
        }
      val rows = body.split("\\\\").map { it.trim() }.filter { it.isNotEmpty() }
      val eqArrXml = buildString {
        append("<m:eqArr>")
        if (rows.isEmpty()) {
          append("<m:e><m:r>$wRPrXml<m:t/></m:r></m:e>")
        } else {
          rows.forEach { row ->
            val cleanedRow = row.replace("&", " ")
            val rowXml = LatexOmmlParser(cleanedRow, sizeHalfPt = sizeHalfPt, bold = bold).parseExpression(emptySet())
            append("<m:e>${nonEmpty(rowXml)}</m:e>")
          }
        }
        append("</m:eqArr>")
      }
      return when (env) {
        "cases", "dcases" ->
          "<m:d><m:dPr><m:begChr m:val=\"{\"/><m:endChr m:val=\"\"/></m:dPr><m:e>$eqArrXml</m:e></m:d>"
        else -> eqArrXml
      }
    }
  }
}
