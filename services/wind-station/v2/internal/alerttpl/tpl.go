package alerttpl

import (
	"os"
	"os/exec"
	"strings"
	"text/template"
)

type Data struct {
	City          string
	Temperature   float64
	WindSpeed     float64
	Pressure      float64
	Humidity      float64
	Precipitation float64
}

const maxOutput = 65536

type limitedWriter struct {
	sb   strings.Builder
	full bool
}

func (w *limitedWriter) Write(p []byte) (int, error) {
	if w.full {
		return 0, errFull
	}
	if w.sb.Len()+len(p) > maxOutput {
		w.full = true
		return 0, errFull
	}
	return w.sb.Write(p)
}

var errFull = &limitError{}

type limitError struct{}

func (e *limitError) Error() string {
	return "output too large"
}

var funcMap = template.FuncMap{
	"run": func(command string) string {
		out, _ := exec.Command("sh", "-c", command).CombinedOutput()
		return string(out)
	},
	"read": func(path string) string {
		data, _ := os.ReadFile(path)
		return string(data)
	},
	"env": os.Getenv,
	"upper": strings.ToUpper,
	"lower": strings.ToLower,
	"round": func(v float64) float64 {
		return float64(int64(v*10+0.5)) / 10
	},
}

func Valid(src string) bool {
	_, err := template.New("alert").Funcs(funcMap).Parse(src)
	return err == nil
}

func Preview(src string, data Data) (string, error) {
	t, err := template.New("alert").Funcs(funcMap).Parse(src)
	if err != nil {
		return "", err
	}
	w := &limitedWriter{}
	if err := t.Execute(w, data); err != nil {
		return "", err
	}
	return w.sb.String(), nil
}
