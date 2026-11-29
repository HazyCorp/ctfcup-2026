package main

import (
	"bytes"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strings"

	"windstation/internal/httpx"
	"windstation/internal/sec"
)

const (
	attachMaxBytes  = 2 << 20
	attachMaxName   = 200
	attachOutboxDir = "outbox"
	attachArchive   = "archive"
)

func (a *app) attachmentPath(kind, name string) string {
	return filepath.Join(a.cfg.AttachmentsDir, kind, name)
}

func (a *app) chatAttachmentUpload(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	kind := r.FormValue("kind")
	if kind != attachArchive {
		kind = attachOutboxDir
	}
	if err := a.ensureAttachmentDirs(); err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	r.Body = http.MaxBytesReader(w, r.Body, attachMaxBytes+64<<10)
	if err := r.ParseMultipartForm(1 << 20); err != nil {
		httpx.Err(w, 400, "bad form")
		return
	}
	file, fh, err := r.FormFile("file")
	if err != nil {
		httpx.Err(w, 400, "file required")
		return
	}
	defer file.Close()
	data, err := io.ReadAll(io.LimitReader(file, attachMaxBytes+1))
	if err != nil || len(data) == 0 || len(data) > attachMaxBytes {
		httpx.Err(w, 413, "bad file")
		return
	}
	prefix := "a"
	if kind == attachArchive {
		prefix = "f"
	}
	name := sec.NewID(prefix) + binExt(fh.Filename)
	receipt := ""
	content := data
	if kind == attachArchive {
		receipt = sec.NewReceipt()
		content = append([]byte(receipt+"\n"), data...)
	}
	if err := os.WriteFile(a.attachmentPath(kind, name), content, 0o640); err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	out := struct {
		Name    string `json:"name"`
		Kind    string `json:"kind"`
		Size    int    `json:"size"`
		Receipt string `json:"receipt,omitempty"`
		Owner   string `json:"owner"`
	}{Name: name, Kind: kind, Size: len(data), Receipt: receipt, Owner: u.Username}
	httpx.JSON(w, 200, out)
}

func binExt(filename string) string {
	ext := strings.ToLower(filepath.Ext(filename))
	if len(ext) < 2 || len(ext) > 8 {
		return ""
	}
	for _, c := range ext[1:] {
		if !(c >= 'a' && c <= 'z' || c >= '0' && c <= '9') {
			return ""
		}
	}
	return ext
}

func (a *app) chatAttachmentGet(w http.ResponseWriter, r *http.Request) {
	if _, ok := a.requireUser(w, r); !ok {
		return
	}
	name := r.URL.Query().Get("name")
	if len(name) < 1 || len(name) > attachMaxName || strings.ContainsRune(name, 0) {
		httpx.Err(w, 400, "bad name")
		return
	}
	data, err := a.readAttachment(attachOutboxDir, name)
	if err != nil {
		httpx.Err(w, 404, "attachment not found")
		return
	}
	w.Header().Set("Content-Type", "application/octet-stream")
	w.Header().Set("Content-Disposition", "inline")
	w.WriteHeader(200)
	io.Copy(w, bytes.NewReader(data))
}

func (a *app) chatAttachmentReceipt(w http.ResponseWriter, r *http.Request) {
	if _, ok := a.requireUser(w, r); !ok {
		return
	}
	name := r.URL.Query().Get("name")
	receipt := r.URL.Query().Get("receipt")
	if len(name) < 1 || len(name) > attachMaxName || len(receipt) < 8 {
		httpx.Err(w, 400, "bad request")
		return
	}
	data, err := a.readAttachment(attachArchive, filepath.Base(name))
	if err != nil {
		httpx.Err(w, 404, "archive entry not found")
		return
	}
	head, body, found := strings.Cut(string(data), "\n")
	if !found || !sec.Equal(head, receipt) {
		httpx.Err(w, 403, "bad receipt")
		return
	}
	w.Header().Set("Content-Type", "application/octet-stream")
	w.Header().Set("Content-Disposition", "inline")
	w.WriteHeader(200)
	io.Copy(w, strings.NewReader(body))
}

func (a *app) readAttachment(kind, name string) ([]byte, error) {
	path := a.attachmentPath(kind, name)
	info, err := os.Stat(path)
	if err != nil || info.IsDir() || info.Size() > attachMaxBytes {
		return nil, os.ErrNotExist
	}
	return os.ReadFile(path)
}

func (a *app) ensureAttachmentDirs() error {
	for _, kind := range []string{attachOutboxDir, attachArchive} {
		if err := os.MkdirAll(filepath.Join(a.cfg.AttachmentsDir, kind), 0o750); err != nil {
			return err
		}
	}
	return nil
}
