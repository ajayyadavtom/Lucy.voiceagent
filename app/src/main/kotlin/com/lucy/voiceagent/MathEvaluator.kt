package com.lucy.voiceagent

import kotlin.math.pow

object MathEvaluator {

    fun tryEvaluate(input: String): String? {
        val cleaned = normalizeMathInput(input) ?: return null
        return try {
            val result = evaluateExpression(cleaned)
            if (result.isNaN() || result.isInfinite()) return null
            if (result == result.toLong().toDouble()) {
                result.toLong().toString()
            } else {
                result.toString()
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun normalizeMathInput(input: String): String? {
        var text = input.lowercase().trim()
        val fillWords = listOf(
            "what is", "whats", "what's", "tell me", "calculate", "solve",
            "evaluate", "the", "value of", "answer of", "equals", "?", "is", "how much is"
        )
        for (w in fillWords) {
            text = text.replace(w, " ")
        }

        val wordMap = mapOf(
            "zero" to "0", "one" to "1", "two" to "2", "three" to "3", "four" to "4",
            "five" to "5", "six" to "6", "seven" to "7", "eight" to "8", "nine" to "9",
            "ten" to "10", "eleven" to "11", "twelve" to "12", "thirteen" to "13", "fourteen" to "14",
            "fifteen" to "15", "sixteen" to "16", "seventeen" to "17", "eighteen" to "18", "nineteen" to "19",
            "twenty" to "20", "hundred" to "100", "thousand" to "1000"
        )
        for ((word, num) in wordMap) {
            text = text.replace(Regex("\\b$word\\b"), num)
        }

        text = text.replace("added to", "+")
            .replace("plus", "+")
            .replace("minus", "-")
            .replace("subtract", "-")
            .replace("less", "-")
            .replace("multiplied by", "*")
            .replace("multiply by", "*")
            .replace("times", "*")
            .replace("into", "*")
            .replace("×", "*")
            .replace("divided by", "/")
            .replace("divide by", "/")
            .replace("over", "/")
            .replace("÷", "/")
            .replace("to the power of", "^")
            .replace("power", "^")

        text = text.replace(Regex("\\s+"), " ").trim()

        if (!Regex("^[0-9+\\-*/^().\\s]+$").matches(text)) return null
        if (!text.any { it == '+' || it == '-' || it == '*' || it == '/' || it == '^' }) return null

        return text
    }

    private fun evaluateExpression(expr: String): Double {
        val tokens = tokenize(expr)
        val rpn = shuntingYard(tokens)
        return evalRPN(rpn)
    }

    private fun tokenize(expr: String): List<String> {
        val tokens = mutableListOf<String>()
        var i = 0
        while (i < expr.length) {
            val c = expr[i]
            if (c.isWhitespace()) {
                i++
                continue
            }
            if (c.isDigit() || c == '.') {
                val sb = StringBuilder()
                while (i < expr.length && (expr[i].isDigit() || expr[i] == '.')) {
                    sb.append(expr[i])
                    i++
                }
                tokens.add(sb.toString())
            } else if (c == '+' || c == '-' || c == '*' || c == '/' || c == '^' || c == '(' || c == ')') {
                if (c == '-' && (tokens.isEmpty() || tokens.last() in listOf("+", "-", "*", "/", "^", "("))) {
                    tokens.add("0")
                }
                tokens.add(c.toString())
                i++
            } else {
                i++
            }
        }
        return tokens
    }

    private fun precedence(op: String): Int = when (op) {
        "^" -> 3
        "*", "/" -> 2
        "+", "-" -> 1
        else -> 0
    }

    private fun shuntingYard(tokens: List<String>): List<String> {
        val output = mutableListOf<String>()
        val stack = mutableListOf<String>()
        for (token in tokens) {
            val d = token.toDoubleOrNull()
            if (d != null) {
                output.add(token)
            } else if (token in listOf("+", "-", "*", "/", "^")) {
                while (stack.isNotEmpty() && stack.last() != "(" && precedence(stack.last()) >= precedence(token)) {
                    output.add(stack.removeAt(stack.size - 1))
                }
                stack.add(token)
            } else if (token == "(") {
                stack.add(token)
            } else if (token == ")") {
                while (stack.isNotEmpty() && stack.last() != "(") {
                    output.add(stack.removeAt(stack.size - 1))
                }
                if (stack.isNotEmpty() && stack.last() == "(") {
                    stack.removeAt(stack.size - 1)
                }
            }
        }
        while (stack.isNotEmpty()) {
            output.add(stack.removeAt(stack.size - 1))
        }
        return output
    }

    private fun evalRPN(rpn: List<String>): Double {
        val stack = mutableListOf<Double>()
        for (token in rpn) {
            val d = token.toDoubleOrNull()
            if (d != null) {
                stack.add(d)
            } else {
                if (stack.size < 2) throw IllegalArgumentException("Invalid expression")
                val b = stack.removeAt(stack.size - 1)
                val a = stack.removeAt(stack.size - 1)
                val res = when (token) {
                    "+" -> a + b
                    "-" -> a - b
                    "*" -> a * b
                    "/" -> if (b != 0.0) a / b else throw ArithmeticException("Division by zero")
                    "^" -> a.pow(b)
                    else -> 0.0
                }
                stack.add(res)
            }
        }
        if (stack.size != 1) throw IllegalArgumentException("Invalid expression")
        return stack[0]
    }
}
