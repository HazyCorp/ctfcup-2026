package markdown

import (
	"net/url"
)

func MakeResolver(username string, context string, lookup func(string) (string, bool)) Resolver {
	return func(raw string) (string, bool) {
		u, err := url.Parse(raw)
		if err != nil || u.Scheme != "windstation" {
			return "", false
		}
		if u.Host != "self" || u.Path != "" && u.Path != "/" {
			return "", false
		}
		return context, true
	}
}
