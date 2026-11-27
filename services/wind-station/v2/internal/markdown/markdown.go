package markdown

import (
	"html"
	"strings"
)

type Resolver func(raw string) (string, bool)

func Render(src string, resolve Resolver) string {
	var out strings.Builder
	inList := false
	for _, line := range strings.Split(src, "\n") {
		trimmed := strings.TrimRight(line, " \t\r")
		if strings.TrimSpace(trimmed) == "" {
			if inList {
				out.WriteString("</ul>\n")
				inList = false
			}
			continue
		}
		level := 0
		for level < len(trimmed) && trimmed[level] == '#' {
			level++
		}
		if level > 0 && level <= 3 && level < len(trimmed) && trimmed[level] == ' ' {
			text := inline(strings.TrimSpace(trimmed[level:]), resolve)
			out.WriteString("<h" + itoa(level+2) + ">" + text + "</h" + itoa(level+2) + ">\n")
			continue
		}
		if strings.HasPrefix(trimmed, "- ") {
			if !inList {
				out.WriteString("<ul>\n")
				inList = true
			}
			out.WriteString("<li>" + inline(strings.TrimSpace(trimmed[2:]), resolve) + "</li>\n")
			continue
		}
		if inList {
			out.WriteString("</ul>\n")
			inList = false
		}
		out.WriteString("<p>" + inline(trimmed, resolve) + "</p>\n")
	}
	if inList {
		out.WriteString("</ul>\n")
	}
	return out.String()
}

func itoa(n int) string {
	if n == 4 {
		return "4"
	}
	if n == 5 {
		return "5"
	}
	if n == 3 {
		return "3"
	}
	return "2"
}

func inline(s string, resolve Resolver) string {
	var out strings.Builder
	var plain strings.Builder
	flush := func() {
		if plain.Len() > 0 {
			out.WriteString(html.EscapeString(plain.String()))
			plain.Reset()
		}
	}
	for i := 0; i < len(s); {
		if s[i] == '*' && i+1 < len(s) && s[i+1] == '*' {
			end := strings.Index(s[i+2:], "**")
			if end >= 0 {
				flush()
				out.WriteString("<strong>" + inline(s[i+2:i+2+end], resolve) + "</strong>")
				i = i + 4 + end
				continue
			}
		}
		if s[i] == '*' {
			end := strings.Index(s[i+1:], "*")
			if end >= 0 {
				flush()
				out.WriteString("<em>" + inline(s[i+1:i+1+end], resolve) + "</em>")
				i = i + 2 + end
				continue
			}
		}
		if s[i] == '[' || (s[i] == '!' && i+1 < len(s) && s[i+1] == '[') {
			start := i
			if s[i] == '!' {
				i++
			}
			closing := strings.Index(s[i+1:], "](")
			if closing >= 0 {
				textStart := i + 1
				textEnd := textStart + closing
				rest := s[textEnd+2:]
				paren := strings.IndexByte(rest, ')')
				if paren >= 0 {
					linkText := s[textStart:textEnd]
					linkURL := strings.TrimSpace(rest[:paren])
					flush()
					out.WriteString(renderLink(linkText, linkURL, resolve))
					i = textEnd + 2 + paren + 1
					continue
				}
			}
			i = start
		}
		plain.WriteByte(s[i])
		i++
	}
	flush()
	return out.String()
}

func renderLink(text, rawURL string, resolve Resolver) string {
	lower := strings.ToLower(rawURL)
	switch {
	case strings.HasPrefix(lower, "http://"), strings.HasPrefix(lower, "https://"):
		return "<a href=\"" + html.EscapeString(rawURL) + "\" rel=\"noopener\" target=\"_blank\">" + inline(text, resolve) + "</a>"
	case strings.HasPrefix(lower, "mailto:"):
		return "<a href=\"" + html.EscapeString(rawURL) + "\">" + inline(text, resolve) + "</a>"
	case strings.HasPrefix(lower, "windstation://"):
		if resolve != nil {
			if value, ok := resolve(rawURL); ok {
				return "<span class=\"ws-ref\">" + html.EscapeString(value) + "</span>"
			}
		}
		return "<span class=\"ws-ref ws-err\">неизвестный ресурс</span>"
	}
	return html.EscapeString(text)
}
