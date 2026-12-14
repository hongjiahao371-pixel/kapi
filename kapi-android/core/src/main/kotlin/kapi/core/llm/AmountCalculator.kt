package kapi.core.llm

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** Bounded decimal expression parser. No eval, binary floating point or intermediate cent rounding. */
object AmountCalculator {
    fun evaluate(expression:String):String {
        val s=expression.replace('×','*').replace('÷','/').replace('−','-').filterNot(Char::isWhitespace)
        require(s.isNotEmpty() && s.length<=160) {"请输入完整算式"}
        var at=0;var terms=0
        val mc=MathContext.DECIMAL128
        fun checked(n:BigDecimal):BigDecimal {require(n.precision()<=60 && n.abs()<=BigDecimal("999999999999999999999999")) {"计算结果超出范围"};return n}
        lateinit var sum: (Int)->BigDecimal
        fun factor(depth:Int):BigDecimal {
            require(depth<=16 && ++terms<=80) {"算式过长"}
            require(at<s.length) {"算式还未完成"}
            var n=when(s[at]) {
                '+' -> {at++;factor(depth+1)}
                '-' -> {at++;factor(depth+1).negate()}
                '(' -> {at++;val v=sum(depth+1);require(at<s.length && s[at]==')') {"请补全括号"};at++;v}
                else -> {
                    val start=at
                    while(at<s.length && (s[at].isDigit()||s[at]=='.'))at++
                    val v=s.substring(start,at)
                    require(Regex("(?:[0-9]{1,12}(?:\\.[0-9]{0,8})?|\\.[0-9]{1,8})").matches(v)) {"请填写有效数字"}
                    BigDecimal(v)
                }
            }
            if(at<s.length && s[at]=='%') {at++;n=n.movePointLeft(2)}
            return checked(n)
        }
        fun product(depth:Int):BigDecimal {
            var n=factor(depth)
            while(at<s.length && s[at] in "*/") {
                val op=s[at++];val v=factor(depth)
                require(op!='/' || v.signum()!=0) {"不能除以零"}
                n=checked(if(op=='*')n.multiply(v,mc) else n.divide(v,mc))
            }
            return n
        }
        sum={depth -> var n=product(depth);while(at<s.length && s[at] in "+-") {val op=s[at++];val v=product(depth);n=checked(if(op=='+')n.add(v,mc) else n.subtract(v,mc))};n}
        val result=sum(0)
        require(at==s.length) {"请检查运算符和括号"}
        require(result.signum()>=0 && result<=BigDecimal("999999999.99")) {"金额需在 0 至 999999999.99 之间"}
        return result.setScale(2,RoundingMode.HALF_UP).toPlainString()
    }
}
