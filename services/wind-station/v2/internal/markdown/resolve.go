package markdown

import (
	"net/url"
	"strings"
)

func MakeResolver(username string, context string, lookup func(string) (string, bool)) Resolver {
	return func(raw string) (string, bool) {
		u, err := url.Parse(raw)
		if err != nil || u.Scheme != "windstation" {
			return "", false
		}
		switch u.Host {
		case "self":
			return context, true
		case "context":
			name := strings.Trim(u.Path, "/")
			if name == "" || len(name) > 64 {
				return "", false
			}
			return lookup(name)
		case "station":
			return "station:" + username, true
		case "username":
			return username, true
		}
		return "", false
	}
}
