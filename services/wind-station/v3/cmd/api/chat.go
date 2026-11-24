package main

import (
	"context"
	"encoding/json"
	"errors"
	"log"
	"net/http"
	"time"

	"google.golang.org/grpc"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/credentials/insecure"
	"google.golang.org/grpc/status"

	"windstation/gen/chatpb"
	"windstation/internal/httpx"
)

const internalMetadataKey = "x-wind-internal"

type internalCreds struct{ secret string }

func (c internalCreds) GetRequestMetadata(context.Context, ...string) (map[string]string, error) {
	return map[string]string{internalMetadataKey: c.secret}, nil
}

func (c internalCreds) RequireTransportSecurity() bool { return false }

func (a *app) initChat() {
	if a.cfg.ChatGRPC == "" {
		return
	}
	conn, err := grpc.NewClient(a.cfg.ChatGRPC,
		grpc.WithTransportCredentials(insecure.NewCredentials()),
		grpc.WithPerRPCCredentials(internalCreds{secret: a.cfg.InternalSecret}),
	)
	if err != nil {
		log.Printf("chat client: %v", err)
		return
	}
	a.chat = chatpb.NewChatServiceClient(conn)
}

const chatTimeout = 5 * time.Second

func validRoomID(room string) bool {
	if len(room) < 1 || len(room) > 64 {
		return false
	}
	for _, c := range room {
		if !(c == '.' || c == '-' || c == '_' ||
			(c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
			return false
		}
	}
	return true
}

func (a *app) chatSend(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	if a.chat == nil {
		httpx.Err(w, 503, "chat unavailable")
		return
	}
	var in struct {
		Room       string `json:"room"`
		Text       string `json:"text"`
		Attachment string `json:"attachment"`
	}
	if err := httpx.Decode(w, r, &in); err != nil {
		httpx.Err(w, 400, "bad json")
		return
	}
	if !validRoomID(in.Room) || len(in.Text) < 1 || len(in.Text) > 4096 || len(in.Attachment) > 64 {
		httpx.Err(w, 422, "bad message")
		return
	}
	if a.cfg.ChatCost > 0 {
		balance, err := a.balanceOf(u.ID)
		if err != nil {
			httpx.Err(w, 500, "store error")
			return
		}
		if balance < a.cfg.ChatCost {
			httpx.Err(w, 402, "not enough balance")
			return
		}
	}
	ctx, cancel := context.WithTimeout(context.Background(), chatTimeout)
	defer cancel()
	rep, err := a.chat.SendMessage(ctx, &chatpb.SendMessageRequest{
		Room: in.Room, User: u.Username, Text: in.Text, Attachment: in.Attachment,
	})
	if err != nil {
		httpx.Err(w, 503, "chat unavailable")
		return
	}
	if _, err := a.charge(u.ID, "chat", in.Room); err != nil && !errors.Is(err, errInsufficient) {
		log.Printf("chat charge: %v", err)
	}
	httpx.JSON(w, 200, struct {
		OK bool   `json:"ok"`
		ID string `json:"id"`
	}{OK: true, ID: rep.GetId()})
}

func messageJSON(msgs []*chatpb.ChatMessage) []map[string]any {
	out := []map[string]any{}
	for _, m := range msgs {
		out = append(out, map[string]any{
			"id":         m.GetId(),
			"room":       m.GetRoom(),
			"user":       m.GetUser(),
			"text":       m.GetText(),
			"created":    m.GetCreated(),
			"attachment": m.GetAttachment(),
		})
	}
	return out
}

func (a *app) roomInfo(ctx context.Context, room string) (*chatpb.Room, error) {
	rep, err := a.chat.GetRoom(ctx, &chatpb.GetRoomRequest{Room: room})
	if err != nil {
		return nil, err
	}
	r := rep.GetRoom()
	if r == nil || r.GetId() == "" {
		return nil, context.DeadlineExceeded
	}
	return r, nil
}

func (a *app) chatList(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	if a.chat == nil {
		httpx.Err(w, 503, "chat unavailable")
		return
	}
	room := r.URL.Query().Get("room")
	if !validRoomID(room) {
		httpx.Err(w, 400, "bad room")
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), chatTimeout)
	defer cancel()
	info, err := a.roomInfo(ctx, room)
	if err != nil {
		httpx.Err(w, 404, "room not found")
		return
	}
	if info.GetUser() != u.Username && !u.IsAdmin {
		httpx.Err(w, 403, "forbidden")
		return
	}
	lm, err := a.chat.ListMessages(ctx, &chatpb.ListMessagesRequest{Room: room})
	if err != nil {
		httpx.Err(w, 503, "chat unavailable")
		return
	}
	httpx.JSON(w, 200, map[string]any{"room": room, "messages": messageJSON(lm.GetMessages())})
}

const searchMaxQuery = 4096

func (a *app) chatSearch(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	if a.chat == nil {
		httpx.Err(w, 503, "chat unavailable")
		return
	}
	var in struct {
		Room  string          `json:"room"`
		Query json.RawMessage `json:"query"`
	}
	if err := httpx.Decode(w, r, &in); err != nil {
		httpx.Err(w, 400, "bad json")
		return
	}
	if !validRoomID(in.Room) || len(in.Query) == 0 || len(in.Query) > searchMaxQuery {
		httpx.Err(w, 422, "bad search")
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), chatTimeout)
	defer cancel()
	rep, err := a.chat.SearchMessages(ctx, &chatpb.SearchMessagesRequest{
		Room: in.Room, User: u.Username, Query: string(in.Query),
	})
	if err != nil {
		if status.Code(err) == codes.InvalidArgument {
			httpx.Err(w, 400, "bad query")
			return
		}
		httpx.Err(w, 503, "chat unavailable")
		return
	}
	httpx.JSON(w, 200, map[string]any{"room": in.Room, "messages": messageJSON(rep.GetMessages())})
}

func (a *app) adminRooms(w http.ResponseWriter, r *http.Request) {
	if _, ok := a.requireAdmin(w, r); !ok {
		return
	}
	if a.chat == nil {
		httpx.Err(w, 503, "chat unavailable")
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), chatTimeout)
	defer cancel()
	rep, err := a.chat.ListRooms(ctx, &chatpb.ListRoomsRequest{})
	if err != nil {
		httpx.Err(w, 503, "chat unavailable")
		return
	}
	rooms := []map[string]any{}
	for _, room := range rep.GetRooms() {
		rooms = append(rooms, map[string]any{
			"id": room.GetId(), "user": room.GetUser(), "created": room.GetCreated(),
		})
	}
	httpx.JSON(w, 200, map[string]any{"rooms": rooms})
}

func (a *app) adminRoom(w http.ResponseWriter, r *http.Request) {
	if _, ok := a.requireAdmin(w, r); !ok {
		return
	}
	if a.chat == nil {
		httpx.Err(w, 503, "chat unavailable")
		return
	}
	room := r.PathValue("id")
	if !validRoomID(room) {
		httpx.Err(w, 400, "bad room")
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), chatTimeout)
	defer cancel()
	if _, err := a.roomInfo(ctx, room); err != nil {
		httpx.Err(w, 404, "room not found")
		return
	}
	lm, err := a.chat.ListMessages(ctx, &chatpb.ListMessagesRequest{Room: room})
	if err != nil {
		httpx.Err(w, 503, "chat unavailable")
		return
	}
	httpx.JSON(w, 200, map[string]any{"room": room, "messages": messageJSON(lm.GetMessages())})
}
