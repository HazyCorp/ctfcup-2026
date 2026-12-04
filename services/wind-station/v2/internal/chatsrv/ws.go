package chatsrv

import (
	"context"
	"encoding/json"
	"net/http"
	"net/url"
	"time"

	"github.com/gorilla/websocket"
)

type identity struct {
	Username string `json:"username"`
	IsAdmin  bool   `json:"is_admin"`
}

type wsServer struct {
	svc     *Service
	apiURL  string
	secret  string
	upgrader websocket.Upgrader
}

func NewHTTP(svc *Service, apiURL, secret string) http.Handler {
	s := &wsServer{
		svc:     svc,
		apiURL:  apiURL,
		secret:  secret,
		upgrader: websocket.Upgrader{
			ReadBufferSize:  4096,
			WriteBufferSize: 4096,
		},
	}
	mux := http.NewServeMux()
	mux.HandleFunc("GET /health", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "text/plain")
		if err := s.svc.store.Ping(); err != nil {
			w.WriteHeader(http.StatusServiceUnavailable)
			w.Write([]byte("store down"))
			return
		}
		w.Write([]byte("ok"))
	})
	mux.HandleFunc("GET /api/chat/ws", s.handle)
	return mux
}

func (s *wsServer) verify(token string) (*identity, bool) {
	if token == "" {
		return nil, false
	}
	target := s.apiURL + "/api/internal/verify?token=" + url.QueryEscape(token)
	req, err := http.NewRequest(http.MethodGet, target, nil)
	if err != nil {
		return nil, false
	}
	req.Header.Set("X-Wind-Station-Internal", s.secret)
	client := &http.Client{Timeout: 3 * time.Second}
	resp, err := client.Do(req)
	if err != nil {
		return nil, false
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		return nil, false
	}
	var id identity
	if err := json.NewDecoder(resp.Body).Decode(&id); err != nil {
		return nil, false
	}
	return &id, true
}

type wsRequest struct {
	Action     string `json:"action"`
	Room       string `json:"room"`
	Text       string `json:"text"`
	Attachment string `json:"attachment"`
}

func (s *wsServer) handle(w http.ResponseWriter, r *http.Request) {
	id, ok := s.verify(r.URL.Query().Get("token"))
	if !ok {
		http.Error(w, "auth required", 401)
		return
	}
	conn, err := s.upgrader.Upgrade(w, r, nil)
	if err != nil {
		return
	}
	defer conn.Close()
	conn.SetReadLimit(8192)
	for {
		if err := conn.SetReadDeadline(time.Now().Add(90 * time.Second)); err != nil {
			return
		}
		var in wsRequest
		if err := conn.ReadJSON(&in); err != nil {
			return
		}
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		switch in.Action {
		case "send":
			msgID, err := s.svc.Send(ctx, in.Room, id.Username, in.Text, in.Attachment)
			if err != nil {
				conn.WriteJSON(map[string]string{"error": "bad message"})
				break
			}
			conn.WriteJSON(map[string]any{"ok": true, "id": msgID})
		case "list":
			room, err := s.svc.Room(ctx, in.Room)
			if err != nil {
				conn.WriteJSON(map[string]string{"error": "bad room"})
				break
			}
			if room == nil {
				conn.WriteJSON(map[string]string{"error": "room not found"})
				break
			}
			if room.Owner != id.Username && !id.IsAdmin {
				conn.WriteJSON(map[string]string{"error": "forbidden"})
				break
			}
			msgs, err := s.svc.Messages(ctx, in.Room)
			if err != nil {
				conn.WriteJSON(map[string]string{"error": "chat unavailable"})
				break
			}
			if msgs == nil {
				msgs = []Msg{}
			}
			conn.WriteJSON(map[string]any{"messages": msgs})
		default:
			conn.WriteJSON(map[string]string{"error": "bad action"})
		}
		cancel()
	}
}
