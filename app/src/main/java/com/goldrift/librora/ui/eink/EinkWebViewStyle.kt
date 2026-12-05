package com.goldrift.librora.ui.eink

object EinkWebViewStyle {
    fun css(): String = """
        html, body {
            margin: 0;
            padding: 24px;
            background: #FFFFFF;
            color: #000000;
        }
        body {
            font-family: sans-serif;
            font-size: 20px;
            line-height: 1.5;
        }
        *, *::before, *::after {
            animation: none !important;
            transition: none !important;
            scroll-behavior: auto !important;
        }
        a, button {
            display: block;
            width: 100%;
            min-height: 64px;
            background: #FFFFFF;
            color: #000000;
            border: 2px solid #000000;
            font-size: 20px;
            font-weight: bold;
        }
    """.trimIndent()

    fun injectStyle(html: String): String {
        val style = "<style>${css()}</style>"
        val headEnd = html.indexOf("</head>", ignoreCase = true)
        if (headEnd >= 0) {
            return html.substring(0, headEnd) + style + html.substring(headEnd)
        }

        val htmlStart = html.indexOf("<html", ignoreCase = true)
        if (htmlStart >= 0) {
            val htmlOpenEnd = html.indexOf('>', htmlStart)
            if (htmlOpenEnd >= 0) {
                return html.substring(0, htmlOpenEnd + 1) + style + html.substring(htmlOpenEnd + 1)
            }
        }

        val doctypeStart = html.indexOf("<!doctype", ignoreCase = true)
        if (doctypeStart >= 0) {
            val doctypeEnd = html.indexOf('>', doctypeStart)
            if (doctypeEnd >= 0) {
                return html.substring(0, doctypeEnd + 1) + style + html.substring(doctypeEnd + 1)
            }
        }

        return style + html
    }
}
