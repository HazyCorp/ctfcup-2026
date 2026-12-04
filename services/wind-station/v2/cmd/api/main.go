package main

import (
	"fmt"
	"log"
	"net/http"
	"os"
	"time"

	"github.com/minio/minio-go/v7"
	"gorm.io/gorm"

	"windstation/gen/chatpb"
	"windstation/internal/config"
	"windstation/internal/httpx"
	"windstation/internal/store"
)

type app struct {
	cfg     config.Config
	db      *gorm.DB
	tickets *gorm.DB
	minio   *minio.Client
	chat    chatpb.ChatServiceClient
}

func main() {
	cfg := config.Load()
	if err := store.Setup(cfg.SetupDSN); err != nil {
		log.Fatal(err)
	}
	db, err := store.Open(cfg.DSN)
	if err != nil {
		log.Fatal(err)
	}
	tickets, err := store.Open(cfg.TicketsDSN)
	if err != nil {
		log.Fatal(err)
	}
	if err := store.SeedAdmin(db, cfg.AdminUser, cfg.AdminPassword); err != nil {
		log.Fatal(err)
	}
	if err := os.MkdirAll(cfg.ExportsDir, 0o755); err != nil {
		log.Fatal(err)
	}
	a := &app{cfg: cfg, db: db, tickets: tickets}
	a.initMinio()
	a.initChat()

	mux := http.NewServeMux()
	mux.HandleFunc("GET /health", func(w http.ResponseWriter, r *http.Request) {
		httpx.JSON(w, 200, map[string]string{"status": "ok"})
	})
	mux.HandleFunc("POST /api/register", a.register)
	mux.HandleFunc("POST /api/login", a.login)
	mux.HandleFunc("GET /api/context", a.getContext)
	mux.HandleFunc("POST /api/context", a.setContext)
	mux.HandleFunc("POST /api/observations", a.createObservation)
	mux.HandleFunc("GET /api/observations", a.listObservations)
	mux.HandleFunc("GET /api/feed", a.feed)
	mux.HandleFunc("POST /api/tickets", a.createTicket)
	mux.HandleFunc("GET /api/tickets", a.listTickets)
	mux.HandleFunc("POST /api/tickets/preview", a.previewTicket)
	mux.HandleFunc("POST /api/tickets/{id}/reply", a.replyTicket)
	mux.HandleFunc("POST /api/templates", a.createTemplate)
	mux.HandleFunc("GET /api/templates", a.listTemplates)
	mux.HandleFunc("POST /api/templates/preview", a.previewTemplate)
	mux.HandleFunc("POST /api/exports/{name}", a.exportPut)
	mux.HandleFunc("GET /api/exports", a.exportGet)
	mux.HandleFunc("POST /api/uploads", a.uploadFile)
	mux.HandleFunc("GET /api/uploads/{id}", a.downloadFile)
	mux.HandleFunc("POST /api/chat/message", a.chatSend)
	mux.HandleFunc("GET /api/chat/messages", a.chatList)
	mux.HandleFunc("GET /api/admin/observations", a.adminObservations)
	mux.HandleFunc("GET /api/admin/tickets", a.adminTickets)
	mux.HandleFunc("GET /api/admin/chat/rooms", a.adminRooms)
	mux.HandleFunc("GET /api/admin/chat/rooms/{id}", a.adminRoom)
	mux.HandleFunc("GET /api/internal/verify", a.internalVerify)

	go a.cleaner()
	srv := &http.Server{
		Addr:              fmt.Sprintf("0.0.0.0:%d", cfg.Port),
		Handler:           mux,
		ReadHeaderTimeout: 5 * time.Second,
	}
	log.Fatal(srv.ListenAndServe())
}
