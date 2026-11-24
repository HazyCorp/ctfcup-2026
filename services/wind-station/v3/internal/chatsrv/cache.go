package chatsrv

import (
	"context"
	"encoding/json"
	"time"

	"github.com/redis/go-redis/v9"
)

type Cache struct {
	rdb *redis.Client
	ttl time.Duration
}

func OpenCache(addr, password string, ttlSeconds int) *Cache {
	rdb := redis.NewClient(&redis.Options{Addr: addr, Password: password})
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	if err := rdb.Ping(ctx).Err(); err != nil {
		return nil
	}
	ttl := time.Duration(ttlSeconds) * time.Second
	if ttl <= 0 {
		ttl = time.Hour
	}
	return &Cache{rdb: rdb, ttl: ttl}
}

func (c *Cache) key(room string) string {
	return "room:" + room
}

func (c *Cache) snapshotKey(room, user string) string {
	return "snapshot:" + user + ":" + room
}

func (c *Cache) Get(room string) ([]Msg, bool) {
	if c == nil {
		return nil, false
	}
	ctx, cancel := context.WithTimeout(context.Background(), time.Second)
	defer cancel()
	v, err := c.rdb.Get(ctx, c.key(room)).Result()
	if err != nil {
		return nil, false
	}
	var msgs []Msg
	if err := json.Unmarshal([]byte(v), &msgs); err != nil {
		return nil, false
	}
	return msgs, true
}

func (c *Cache) Set(room string, msgs []Msg) {
	if c == nil {
		return
	}
	data, err := json.Marshal(msgs)
	if err != nil {
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), time.Second)
	defer cancel()
	c.rdb.Set(ctx, c.key(room), data, 60*time.Second)
}

func (c *Cache) Del(room string) {
	if c == nil {
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), time.Second)
	defer cancel()
	c.rdb.Del(ctx, c.key(room))
}

func (c *Cache) Snapshot(room, user string) ([]Msg, bool) {
	if c == nil {
		return nil, false
	}
	ctx, cancel := context.WithTimeout(context.Background(), time.Second)
	defer cancel()
	v, err := c.rdb.Get(ctx, c.snapshotKey(room, user)).Result()
	if err != nil {
		return nil, false
	}
	var msgs []Msg
	if err := json.Unmarshal([]byte(v), &msgs); err != nil {
		return nil, false
	}
	return msgs, true
}

func (c *Cache) Remember(room, user string, msgs []Msg) {
	if c == nil {
		return
	}
	data, err := json.Marshal(msgs)
	if err != nil {
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), time.Second)
	defer cancel()
	c.rdb.SetNX(ctx, c.snapshotKey(room, user), data, c.ttl)
}
