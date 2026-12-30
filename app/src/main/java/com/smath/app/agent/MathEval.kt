package com.smath.app.agent

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.tanh

/** Small, dependency-free complex number used by the calculator and function plots. */
data class ComplexNumber(val re: Double, val im: Double = 0.0) {
    operator fun plus(other: ComplexNumber) = ComplexNumber(re + other.re, im + other.im)
    operator fun minus(other: ComplexNumber) = ComplexNumber(re - other.re, im - other.im)
    operator fun times(other: ComplexNumber) = ComplexNumber(
        re * other.re - im * other.im,
        re * other.im + im * other.re
    )

    operator fun div(other: ComplexNumber): ComplexNumber {
        val d = other.re * other.re + other.im * other.im
        if (d == 0.0) throw MathEvalException("除数不能为 0")
        return ComplexNumber(
            (re * other.re + im * other.im) / d,
            (im * other.re - re * other.im) / d
        )
    }

    fun pow(other: ComplexNumber): ComplexNumber {
        if (other.im == 0.0 && other.re == 0.0) return ComplexNumber(1.0)
        if (im == 0.0 && re == 0.0 && other.im == 0.0 && other.re > 0.0) return ComplexNumber(0.0)
        if (im == 0.0 && re > 0.0 && other.im == 0.0) {
            return ComplexNumber(re.pow(other.re))
        }
        val log = complexLn()
        return (log * other).complexExp()
    }

    fun magnitude(): Double = hypot(re, im)

    fun isReal(): Boolean = abs(im) < 1e-10
}

class MathEvalException(message: String, val position: Int = -1) : Exception(message)

/** 预编译后的数学表达式 AST：同一函数采样数千点时无需重复词法/语法解析。 */
class CompiledMathExpr internal constructor(private val root: ExprNode) {
    fun eval(x: Double? = null): ComplexNumber {
        val value = root.eval(x)
        if (value.re.isNaN() || value.im.isNaN()) throw MathEvalException("结果不是有效数字")
        return value
    }
}

private object CompiledExprCache {
    private const val MAX_ENTRIES = 256
    private val map = object : LinkedHashMap<String, CompiledMathExpr>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CompiledMathExpr>?): Boolean =
            size > MAX_ENTRIES
    }

    fun getOrCompile(expression: String): CompiledMathExpr {
        synchronized(map) {
            map[expression]?.let { return it }
        }
        val compiled = CompiledMathExpr(ExprCompiler(expression).compile())
        synchronized(map) {
            map[expression] = compiled
        }
        return compiled
    }
}

/** Compiles [expression] into a reusable AST (cached by expression string). */
fun compileMath(expression: String): CompiledMathExpr =
    CompiledExprCache.getOrCompile(expression)

/** Evaluates a numeric expression. [x] supplies the variable used by function plots. */
fun evalMath(expression: String, x: Double? = null): ComplexNumber =
    compileMath(expression).eval(x)

fun formatComplex(value: ComplexNumber): String {
    fun number(v: Double): String {
        if (v.isNaN() || v.isInfinite()) return v.toString()
        if (abs(v) < 1e-10) return "0"
        val rounded = if (abs(v) >= 1e6 || abs(v) < 1e-4) {
            String.format(java.util.Locale.US, "%.6e", v)
        } else {
            String.format(java.util.Locale.US, "%.10f", v).trimEnd('0').trimEnd('.')
        }
        return rounded
    }
    val real = number(value.re)
    val imag = number(value.im)
    return when {
        abs(value.im) < 1e-10 -> real
        abs(value.re) < 1e-10 -> if (imag == "1") "i" else if (imag == "-1") "-i" else "${imag}i"
        value.im > 0 -> "$real + ${if (imag == "1") "i" else "${imag}i"}"
        else -> "$real - ${if (imag == "-1") "i" else "${imag.removePrefix("-")}i"}"
    }
}

private fun Double.pow(exponent: Double): Double = Math.pow(this, exponent)

private fun ComplexNumber.complexExp() = ComplexNumber(
    exp(re) * cos(im),
    exp(re) * sin(im)
)

private fun ComplexNumber.complexLn(): ComplexNumber {
    if (re == 0.0 && im == 0.0) throw MathEvalException("对数参数不能为 0")
    return ComplexNumber(ln(magnitude()), atan2(im, re))
}

private fun ComplexNumber.complexSqrt(): ComplexNumber {
    if (im == 0.0 && re >= 0.0) return ComplexNumber(sqrt(re))
    val r = sqrt(magnitude())
    val theta = atan2(im, re) / 2.0
    return ComplexNumber(r * cos(theta), r * sin(theta))
}

internal sealed interface ExprNode {
    fun eval(x: Double?): ComplexNumber

    class Const(private val value: ComplexNumber) : ExprNode {
        override fun eval(x: Double?): ComplexNumber = value
    }

    class VarX(private val startPos: Int) : ExprNode {
        override fun eval(x: Double?): ComplexNumber =
            x?.let(::ComplexNumber) ?: throw MathEvalException("这里不允许变量 x", startPos)
    }

    class Neg(private val inner: ExprNode) : ExprNode {
        override fun eval(x: Double?): ComplexNumber {
            val v = inner.eval(x)
            return ComplexNumber(-v.re, -v.im)
        }
    }

    class Binary(private val op: Char, private val left: ExprNode, private val right: ExprNode) : ExprNode {
        override fun eval(x: Double?): ComplexNumber {
            val a = left.eval(x)
            val b = right.eval(x)
            return when (op) {
                '+' -> a + b
                '-' -> a - b
                '*' -> a * b
                '/' -> a / b
                '^' -> a.pow(b)
                else -> throw MathEvalException("未知运算符“$op”")
            }
        }
    }

    class UnaryFn(private val name: String, private val arg: ExprNode, private val startPos: Int) : ExprNode {
        override fun eval(x: Double?): ComplexNumber {
            val z = arg.eval(x)
            fun realOnly(): Double {
                if (!z.isReal()) throw MathEvalException("函数 $name 目前只支持实数", startPos)
                return z.re
            }
            return when (name) {
                "sin" -> ComplexNumber(sin(realOnly()))
                "cos" -> ComplexNumber(cos(realOnly()))
                "tan" -> ComplexNumber(tan(realOnly()))
                "asin" -> ComplexNumber(asin(realOnly()))
                "acos" -> ComplexNumber(acos(realOnly()))
                "atan" -> ComplexNumber(atan(realOnly()))
                "sinh" -> ComplexNumber(sinh(realOnly()))
                "cosh" -> ComplexNumber(cosh(realOnly()))
                "tanh" -> ComplexNumber(tanh(realOnly()))
                "sqrt" -> z.complexSqrt()
                "abs" -> ComplexNumber(z.magnitude())
                "exp" -> z.complexExp()
                "ln" -> z.complexLn()
                "log10" -> z.complexLn() / LN_10
                "floor" -> ComplexNumber(floor(realOnly()))
                "ceil" -> ComplexNumber(ceil(realOnly()))
                "round" -> ComplexNumber(round(realOnly()))
                "re" -> ComplexNumber(z.re)
                "im" -> ComplexNumber(z.im)
                "conj" -> ComplexNumber(z.re, -z.im)
                "arg" -> ComplexNumber(atan2(z.im, z.re))
                else -> throw MathEvalException("未知函数“$name”", startPos)
            }
        }
    }

    class Log2Fn(private val base: ExprNode, private val value: ExprNode) : ExprNode {
        override fun eval(x: Double?): ComplexNumber =
            value.eval(x).complexLn() / base.eval(x).complexLn()
    }

    companion object {
        private val LN_10 = ComplexNumber(ln(10.0))
    }
}

private val KNOWN_UNARY_FUNCTIONS = setOf(
    "sin", "cos", "tan", "asin", "acos", "atan",
    "sinh", "cosh", "tanh", "sqrt", "abs", "exp",
    "ln", "log10", "floor", "ceil", "round",
    "re", "im", "conj", "arg"
)

private class ExprCompiler(private val source: String) {
    private var pos = 0

    fun compile(): ExprNode {
        if (source.isBlank()) throw MathEvalException("表达式为空", 0)
        val node = parseAddSub()
        skipSpaces()
        if (pos < source.length) throw MathEvalException("无法识别的字符“${source[pos]}”", pos)
        return node
    }

    private fun parseAddSub(): ExprNode {
        var node = parseMulDiv()
        while (true) {
            skipSpaces()
            node = when {
                match('+') -> ExprNode.Binary('+', node, parseMulDiv())
                match('-') -> ExprNode.Binary('-', node, parseMulDiv())
                else -> return node
            }
        }
    }

    private fun parseMulDiv(): ExprNode {
        var node = parseUnary()
        while (true) {
            skipSpaces()
            node = when {
                match('*') -> ExprNode.Binary('*', node, parseUnary())
                match('/') -> ExprNode.Binary('/', node, parseUnary())
                // 2x, 2pi, 3i, 2(x+1) 这样的隐式乘法。
                pos < source.length && (source[pos].isLetterOrDigit() || source[pos] == '(') -> {
                    ExprNode.Binary('*', node, parseUnary())
                }
                else -> return node
            }
        }
    }

    private fun parseUnary(): ExprNode {
        skipSpaces()
        if (match('+')) return parseUnary()
        if (match('-')) return ExprNode.Neg(parseUnary())
        return parsePower()
    }

    private fun parsePower(): ExprNode {
        val base = parsePrimary()
        skipSpaces()
        return if (match('^')) ExprNode.Binary('^', base, parseUnary()) else base
    }

    private fun parsePrimary(): ExprNode {
        skipSpaces()
        if (pos >= source.length) throw MathEvalException("表达式意外结束", pos)
        if (match('(')) {
            val node = parseAddSub()
            skipSpaces()
            if (!match(')')) throw MathEvalException("缺少右括号", pos)
            return node
        }
        if (source[pos].isDigit() || (source[pos] == '.' && pos + 1 < source.length && source[pos + 1].isDigit())) {
            return parseNumber()
        }
        if (source[pos].isLetter() || source[pos] == '_') {
            return parseIdentifier()
        }
        throw MathEvalException("无法识别的字符“${source[pos]}”", pos)
    }

    private fun parseNumber(): ExprNode {
        val start = pos
        while (pos < source.length && source[pos].isDigit()) pos++
        if (pos < source.length && source[pos] == '.') {
            pos++
            while (pos < source.length && source[pos].isDigit()) pos++
        }
        if (pos < source.length && (source[pos] == 'e' || source[pos] == 'E')) {
            val exponentStart = pos
            pos++
            if (pos < source.length && (source[pos] == '+' || source[pos] == '-')) pos++
            val digitsStart = pos
            while (pos < source.length && source[pos].isDigit()) pos++
            if (digitsStart == pos) pos = exponentStart
        }
        val text = source.substring(start, pos)
        val value = text.toDoubleOrNull() ?: throw MathEvalException("无效数字“$text”", start)
        return ExprNode.Const(ComplexNumber(value))
    }

    private fun parseIdentifier(): ExprNode {
        val start = pos
        while (pos < source.length && (source[pos].isLetterOrDigit() || source[pos] == '_')) pos++
        val name = source.substring(start, pos)
        skipSpaces()
        if (match('(')) {
            val args = mutableListOf<ExprNode>()
            if (!peek(')')) {
                while (true) {
                    args += parseAddSub()
                    skipSpaces()
                    if (!match(',')) break
                }
            }
            skipSpaces()
            if (!match(')')) throw MathEvalException("函数 $name 缺少右括号", pos)
            val lower = name.lowercase()
            if (lower == "log" && args.size == 2) {
                return ExprNode.Log2Fn(args[0], args[1])
            }
            if (args.size != 1) throw MathEvalException("函数 $name 需要 1 个参数", start)
            if (lower !in KNOWN_UNARY_FUNCTIONS) throw MathEvalException("未知函数“$name”", start)
            return ExprNode.UnaryFn(lower, args[0], start)
        }
        return when (name.lowercase()) {
            "pi" -> ExprNode.Const(ComplexNumber(PI))
            "e" -> ExprNode.Const(ComplexNumber(Math.E))
            "i", "j" -> ExprNode.Const(ComplexNumber(0.0, 1.0))
            "x" -> ExprNode.VarX(start)
            else -> throw MathEvalException("未知的符号“$name”", start)
        }
    }

    private fun skipSpaces() {
        while (pos < source.length && source[pos].isWhitespace()) pos++
    }

    private fun peek(ch: Char): Boolean {
        skipSpaces()
        return pos < source.length && source[pos] == ch
    }

    private fun match(ch: Char): Boolean {
        skipSpaces()
        if (pos < source.length && source[pos] == ch) {
            pos++
            return true
        }
        return false
    }
}
