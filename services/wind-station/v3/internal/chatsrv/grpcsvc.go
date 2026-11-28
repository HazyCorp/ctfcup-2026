package chatsrv

import (
	"context"

	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"

	"windstation/gen/chatpb"
)

type Service struct {
	chatpb.UnimplementedChatServiceServer
	store *Store
	cache *Cache
}

func NewService(st *Store, c *Cache) *Service {
	return &Service{store: st, cache: c}
}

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

func (s *Service) Send(ctx context.Context, room, user, text, attachment string) (string, error) {
	if !validRoomID(room) || len(user) < 1 || len(user) > 64 || len(text) < 1 || len(text) > 4096 || len(attachment) > 64 {
		return "", status.Error(codes.InvalidArgument, "bad request")
	}
	if err := s.store.EnsureRoom(ctx, room, user); err != nil {
		return "", status.Error(codes.Internal, "store error")
	}
	m := Msg{Room: room, User: user, Text: text, Attachment: attachment}
	if err := s.store.AddMessage(ctx, &m); err != nil {
		return "", status.Error(codes.Internal, "store error")
	}
	s.cache.Del(room)
	return m.ID, nil
}

func (s *Service) Messages(ctx context.Context, room string) ([]Msg, error) {
	if !validRoomID(room) {
		return nil, status.Error(codes.InvalidArgument, "bad request")
	}
	if msgs, ok := s.cache.Get(room); ok {
		return msgs, nil
	}
	msgs, err := s.store.ListMessages(ctx, room)
	if err != nil {
		return nil, status.Error(codes.Internal, "store error")
	}
	s.cache.Set(room, msgs)
	return msgs, nil
}

func (s *Service) Room(ctx context.Context, room string) (*RoomInfo, error) {
	if !validRoomID(room) {
		return nil, status.Error(codes.InvalidArgument, "bad request")
	}
	info, err := s.store.GetRoom(ctx, room)
	if err != nil {
		return nil, status.Error(codes.Internal, "store error")
	}
	return info, nil
}

func (s *Service) SendMessage(ctx context.Context, req *chatpb.SendMessageRequest) (*chatpb.SendMessageReply, error) {
	id, err := s.Send(ctx, req.GetRoom(), req.GetUser(), req.GetText(), req.GetAttachment())
	if err != nil {
		return nil, err
	}
	return &chatpb.SendMessageReply{Id: id}, nil
}

func (s *Service) ListMessages(ctx context.Context, req *chatpb.ListMessagesRequest) (*chatpb.ListMessagesReply, error) {
	msgs, err := s.Messages(ctx, req.GetRoom())
	if err != nil {
		return nil, err
	}
	rep := &chatpb.ListMessagesReply{}
	for _, m := range msgs {
		rep.Messages = append(rep.Messages, &chatpb.ChatMessage{
			Id: m.ID, Room: m.Room, User: m.User, Text: m.Text,
			Created: m.Created, Attachment: m.Attachment,
		})
	}
	return rep, nil
}

func (s *Service) GetRoom(ctx context.Context, req *chatpb.GetRoomRequest) (*chatpb.GetRoomReply, error) {
	info, err := s.Room(ctx, req.GetRoom())
	if err != nil {
		return nil, err
	}
	if info == nil {
		return &chatpb.GetRoomReply{}, nil
	}
	return &chatpb.GetRoomReply{Room: &chatpb.Room{
		Id: info.ID, User: info.Owner, Created: info.Created,
	}}, nil
}

func toPB(msgs []Msg) []*chatpb.ChatMessage {
	out := make([]*chatpb.ChatMessage, 0, len(msgs))
	for _, m := range msgs {
		out = append(out, &chatpb.ChatMessage{
			Id: m.ID, Room: m.Room, User: m.User, Text: m.Text,
			Created: m.Created, Attachment: m.Attachment,
		})
	}
	return out
}

func (s *Service) SearchMessages(ctx context.Context, req *chatpb.SearchMessagesRequest) (*chatpb.SearchMessagesReply, error) {
	msgs, err := s.Search(ctx, req.GetRoom(), req.GetUser(), req.GetQuery())
	if err != nil {
		return nil, err
	}
	return &chatpb.SearchMessagesReply{Messages: toPB(msgs)}, nil
}

func (s *Service) ListRooms(ctx context.Context, req *chatpb.ListRoomsRequest) (*chatpb.ListRoomsReply, error) {
	rooms, err := s.store.ListRooms(ctx)
	if err != nil {
		return nil, status.Error(codes.Internal, "store error")
	}
	rep := &chatpb.ListRoomsReply{}
	for _, r := range rooms {
		rep.Rooms = append(rep.Rooms, &chatpb.Room{
			Id: r.ID, User: r.Owner, Created: r.Created,
		})
	}
	return rep, nil
}
