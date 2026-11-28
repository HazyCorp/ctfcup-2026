package main

import (
	"bytes"
	"context"
	"io"
	"log"
	"net/http"
	"time"

	"github.com/minio/minio-go/v7"
	"github.com/minio/minio-go/v7/pkg/credentials"

	"windstation/internal/httpx"
	"windstation/internal/sec"
)

const uploadsMaxBytes = 2 << 20

func (a *app) initMinio() {
	if a.cfg.S3Endpoint == "" || a.cfg.S3Key == "" {
		return
	}
	mc, err := minio.New(a.cfg.S3Endpoint, &minio.Options{
		Creds:  credentials.NewStaticV4(a.cfg.S3Key, a.cfg.S3Secret, ""),
		Secure: false,
	})
	if err != nil {
		log.Printf("s3 client: %v", err)
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), 120*time.Second)
	defer cancel()
	for {
		exists, err := mc.BucketExists(ctx, a.cfg.S3Bucket)
		if err == nil && !exists {
			err = mc.MakeBucket(ctx, a.cfg.S3Bucket, minio.MakeBucketOptions{})
		}
		if err == nil {
			a.minio = mc
			return
		}
		select {
		case <-ctx.Done():
			log.Printf("s3 bucket init failed: %v", err)
			return
		case <-time.After(2 * time.Second):
		}
	}
}

func (a *app) uploadFile(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	if a.minio == nil {
		httpx.Err(w, 503, "storage unavailable")
		return
	}
	r.Body = http.MaxBytesReader(w, r.Body, uploadsMaxBytes+64<<10)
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
	data, err := io.ReadAll(io.LimitReader(file, uploadsMaxBytes+1))
	if err != nil || len(data) == 0 || len(data) > uploadsMaxBytes {
		httpx.Err(w, 413, "bad file")
		return
	}
	contentType := fh.Header.Get("Content-Type")
	if contentType == "" {
		contentType = "application/octet-stream"
	}
	id := sec.NewID("up")
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	_, err = a.minio.PutObject(ctx, a.cfg.S3Bucket, id, bytes.NewReader(data),
		int64(len(data)), minio.PutObjectOptions{ContentType: contentType})
	if err != nil {
		log.Printf("put object: %v", err)
		httpx.Err(w, 503, "storage unavailable")
		return
	}
	_, err = a.db.Exec(
		`INSERT INTO uploads (id, user_id, name, content_type, created) VALUES ($1, $2, $3, $4, $5)`,
		id, u.ID, fh.Filename, contentType, nowF(),
	)
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	httpx.JSON(w, 200, struct {
		ID  string `json:"id"`
		URL string `json:"url"`
	}{ID: id, URL: "/api/uploads/" + id})
}

func validUploadID(id string) bool {
	if len(id) < 1 || len(id) > 64 {
		return false
	}
	for _, c := range id {
		if !(c == '_' || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
			return false
		}
	}
	return true
}

func (a *app) downloadFile(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	if a.minio == nil {
		httpx.Err(w, 503, "storage unavailable")
		return
	}
	id := r.PathValue("id")
	if !validUploadID(id) {
		httpx.Err(w, 404, "not found")
		return
	}
	var ownerID int64
	var contentType string
	err := a.db.QueryRow(`SELECT user_id, content_type FROM uploads WHERE id = $1`, id).Scan(&ownerID, &contentType)
	if err != nil {
		httpx.Err(w, 404, "not found")
		return
	}
	if ownerID != u.ID && !u.IsAdmin {
		httpx.Err(w, 403, "forbidden")
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	obj, err := a.minio.GetObject(ctx, a.cfg.S3Bucket, id, minio.GetObjectOptions{})
	if err != nil {
		httpx.Err(w, 503, "storage unavailable")
		return
	}
	defer obj.Close()
	if _, err := obj.Stat(); err != nil {
		httpx.Err(w, 404, "not found")
		return
	}
	w.Header().Set("Content-Type", contentType)
	w.Header().Set("Content-Disposition", "inline")
	w.WriteHeader(200)
	io.Copy(w, obj)
}
