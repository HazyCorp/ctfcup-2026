package chatsrv

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"errors"
	"time"

	"go.mongodb.org/mongo-driver/bson"
	"go.mongodb.org/mongo-driver/mongo"
	"go.mongodb.org/mongo-driver/mongo/options"
)

type Msg struct {
	ID         string  `json:"id" bson:"_id"`
	Room       string  `json:"room" bson:"room"`
	User       string  `json:"user" bson:"user"`
	Text       string  `json:"text" bson:"text"`
	Created    float64 `json:"created" bson:"created"`
	Attachment string  `json:"attachment" bson:"attachment"`
}

type RoomInfo struct {
	ID      string  `json:"id" bson:"_id"`
	Owner   string  `json:"owner" bson:"owner"`
	Created float64 `json:"created" bson:"created"`
}

type Store struct {
	client *mongo.Client
	db     *mongo.Database
}

func newID(prefix string) string {
	b := make([]byte, 6)
	rand.Read(b)
	return prefix + "_" + hex.EncodeToString(b)
}

func nowF() float64 {
	return float64(time.Now().UnixMicro()) / 1e6
}

func (st *Store) Ping() error {
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	return st.client.Ping(ctx, nil)
}

func OpenStore(uri string) (*Store, error) {
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Minute)
	defer cancel()
	client, err := mongo.Connect(ctx, options.Client().ApplyURI(uri))
	if err != nil {
		return nil, err
	}
	for i := 0; i < 60; i++ {
		if err = client.Ping(ctx, nil); err == nil {
			break
		}
		time.Sleep(2 * time.Second)
	}
	if err != nil {
		return nil, err
	}
	db := client.Database("windchat")
	db.Collection("messages").Indexes().CreateOne(ctx, mongo.IndexModel{
		Keys: bson.D{{Key: "room", Value: 1}, {Key: "created", Value: 1}},
	})
	db.Collection("rooms").Indexes().CreateOne(ctx, mongo.IndexModel{
		Keys: bson.D{{Key: "created", Value: 1}},
	})
	return &Store{client: client, db: db}, nil
}

func (s *Store) EnsureRoom(ctx context.Context, room, user string) error {
	_, err := s.db.Collection("rooms").UpdateOne(ctx,
		bson.M{"_id": room},
		bson.M{"$setOnInsert": bson.M{"owner": user, "created": nowF()}},
		options.Update().SetUpsert(true),
	)
	return err
}

func (s *Store) AddMessage(ctx context.Context, m *Msg) error {
	m.ID = newID("m")
	m.Created = nowF()
	_, err := s.db.Collection("messages").InsertOne(ctx, m)
	return err
}

func (s *Store) ListMessages(ctx context.Context, room string) ([]Msg, error) {
	cur, err := s.db.Collection("messages").Find(ctx, bson.M{"room": room},
		options.Find().SetSort(bson.D{{Key: "created", Value: 1}}).SetLimit(100))
	if err != nil {
		return nil, err
	}
	defer cur.Close(ctx)
	var list []Msg
	if err := cur.All(ctx, &list); err != nil {
		return nil, err
	}
	return list, nil
}

func (s *Store) SearchMessages(ctx context.Context, filter bson.D, limit int) ([]Msg, error) {
	cur, err := s.db.Collection("messages").Find(ctx, filter,
		options.Find().SetSort(bson.D{{Key: "created", Value: 1}}).SetLimit(int64(limit)))
	if err != nil {
		return nil, err
	}
	defer cur.Close(ctx)
	var list []Msg
	if err := cur.All(ctx, &list); err != nil {
		return nil, err
	}
	return list, nil
}

func (s *Store) GetRoom(ctx context.Context, id string) (*RoomInfo, error) {
	var room RoomInfo
	err := s.db.Collection("rooms").FindOne(ctx, bson.M{"_id": id}).Decode(&room)
	if errors.Is(err, mongo.ErrNoDocuments) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	return &room, nil
}

func (s *Store) ListRooms(ctx context.Context) ([]RoomInfo, error) {
	cur, err := s.db.Collection("rooms").Find(ctx, bson.M{},
		options.Find().SetSort(bson.D{{Key: "created", Value: -1}}).SetLimit(200))
	if err != nil {
		return nil, err
	}
	defer cur.Close(ctx)
	var list []RoomInfo
	if err := cur.All(ctx, &list); err != nil {
		return nil, err
	}
	return list, nil
}

func (s *Store) Sweep(ctx context.Context, bound float64) {
	s.db.Collection("messages").DeleteMany(ctx, bson.M{"created": bson.M{"$lt": bound}})
	s.db.Collection("rooms").DeleteMany(ctx, bson.M{"created": bson.M{"$lt": bound}})
}

func (s *Store) RunCleaner(ttlSeconds int) {
	for {
		time.Sleep(60 * time.Second)
		ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
		s.Sweep(ctx, float64(time.Now().Unix())-float64(ttlSeconds))
		cancel()
	}
}
