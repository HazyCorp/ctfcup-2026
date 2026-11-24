package main

import (
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"
	"unicode"

	"windstation/internal/httpx"
	"windstation/internal/sec"
)

const exportsMaxBody = 4096
const receiptLen = 32

func validExportName(name string) bool {
	if len(name) < 1 || len(name) > 64 || strings.Contains(name, "..") {
		return false
	}
	first := rune(name[0])
	if !unicode.IsLetter(first) && !unicode.IsDigit(first) {
		return false
	}
	for _, c := range name {
		if !(c == '.' || c == '-' || c == '_' ||
			(c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
			return false
		}
	}
	return true
}

func (a *app) exportPut(w http.ResponseWriter, r *http.Request) {
	name := r.PathValue("name")
	if !validExportName(name) {
		httpx.Err(w, 400, "bad name")
		return
	}
	body, err := io.ReadAll(http.MaxBytesReader(w, r.Body, exportsMaxBody+1))
	if err != nil || len(body) > exportsMaxBody {
		httpx.Err(w, 413, "too large")
		return
	}
	if len(body) == 0 {
		httpx.Err(w, 400, "empty body")
		return
	}
	receipt := sec.NewReceipt()
	content := append([]byte(receipt+"\n"), body...)
	if err := os.WriteFile(filepath.Join(a.cfg.ExportsDir, name), content, 0o644); err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	a.pruneExports()
	httpx.JSON(w, 200, struct {
		Name    string `json:"name"`
		Receipt string `json:"receipt"`
	}{Name: name, Receipt: receipt})
}

func (a *app) exportGet(w http.ResponseWriter, r *http.Request) {
	name := r.URL.Query().Get("name")
	receipt := r.URL.Query().Get("receipt")
	if !validExportName(name) || len(receipt) != receiptLen {
		httpx.Err(w, 404, "not found")
		return
	}
	content, err := os.ReadFile(filepath.Join(a.cfg.ExportsDir, name))
	if err != nil || len(content) < receiptLen+1 || string(content[:receiptLen]) != receipt {
		httpx.Err(w, 404, "not found")
		return
	}
	w.Header().Set("Content-Type", "text/plain; charset=utf-8")
	w.WriteHeader(200)
	w.Write(content[receiptLen+1:])
}

func (a *app) pruneExports() {
	bound := time.Now().Add(-time.Duration(a.cfg.TTLSeconds) * time.Second)
	entries, err := os.ReadDir(a.cfg.ExportsDir)
	if err != nil {
		return
	}
	for _, e := range entries {
		if e.IsDir() {
			continue
		}
		info, err := e.Info()
		if err != nil {
			continue
		}
		if info.ModTime().Before(bound) {
			os.Remove(filepath.Join(a.cfg.ExportsDir, e.Name()))
		}
	}
}
