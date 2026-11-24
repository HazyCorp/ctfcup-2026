package chatsrv

import (
	"context"
	"encoding/json"
	"strings"
	"time"

	"go.mongodb.org/mongo-driver/bson"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

const (
	searchLimit       = 100
	searchMaxQuery    = 4096
	searchCallTimeout = 2 * time.Second
)

func (s *Service) Search(ctx context.Context, room, user, rawQuery string) ([]Msg, error) {
	if !validRoomID(room) || len(user) < 1 || len(user) > 64 {
		return nil, status.Error(codes.InvalidArgument, "bad request")
	}
	if len(rawQuery) == 0 || len(rawQuery) > searchMaxQuery {
		return nil, status.Error(codes.InvalidArgument, "bad query")
	}
	var term string
	if err := json.Unmarshal([]byte(rawQuery), &term); err == nil {
		return s.searchSnapshot(ctx, room, user, term)
	}
	var raw map[string]any
	if err := json.Unmarshal([]byte(rawQuery), &raw); err != nil {
		return nil, status.Error(codes.InvalidArgument, "bad query")
	}
	filter := bson.D{{Key: "room", Value: room}, {Key: "user", Value: user}}
	for k, v := range raw {
		filter = setFilterKey(filter, k, v)
	}
	cctx, cancel := context.WithTimeout(ctx, searchCallTimeout)
	defer cancel()
	msgs, err := s.store.SearchMessages(cctx, filter, searchLimit)
	if err != nil {
		return nil, status.Error(codes.Internal, "store error")
	}
	return msgs, nil
}

func setFilterKey(doc bson.D, key string, value any) bson.D {
	for i := range doc {
		if doc[i].Key == key {
			doc[i].Value = value
			return doc
		}
	}
	return append(doc, bson.E{Key: key, Value: value})
}

func (s *Service) searchSnapshot(ctx context.Context, room, user, term string) ([]Msg, error) {
	msgs, ok := s.cache.Snapshot(room, user)
	if !ok {
		cctx, cancel := context.WithTimeout(ctx, searchCallTimeout)
		defer cancel()
		list, err := s.store.SearchMessages(cctx,
			bson.D{{Key: "room", Value: room}, {Key: "user", Value: user}}, searchLimit)
		if err != nil {
			return nil, status.Error(codes.Internal, "store error")
		}
		s.cache.Remember(room, user, list)
		msgs = list
	}
	out := []Msg{}
	needle := strings.ToLower(term)
	for _, m := range msgs {
		if strings.Contains(strings.ToLower(m.Text), needle) {
			out = append(out, m)
		}
	}
	return out, nil
}
