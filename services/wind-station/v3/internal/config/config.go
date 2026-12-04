package config

import (
	"os"
	"strconv"
	"strings"
)

type Config struct {
	Port           int
	DSN            string
	TicketsDSN     string
	SetupDSN       string
	BillingDSN     string
	LogsDSN        string
	AdminUser      string
	AdminPassword  string
	TTLSeconds     int
	LoginFailTTL   int
	ChatCost       int64
	AttachmentsDir string
	CacheTTL       int
	ChatGRPC       string
	S3Endpoint     string
	S3Key          string
	S3Secret       string
	S3Bucket       string
	InternalSecret string
	APIURL         string
	MongoURI       string
	RedisAddr      string
	RedisPass      string
	GRPCPort       int
	WSPort         int
}

func envStr(name, def string) string {
	if v := os.Getenv(name); v != "" {
		return v
	}
	return def
}

func envSecret(name string) string {
	if v := os.Getenv(name); v != "" {
		return v
	}
	if f := os.Getenv(name + "_FILE"); f != "" {
		b, err := os.ReadFile(f)
		if err != nil {
			return ""
		}
		return strings.TrimSpace(string(b))
	}
	return ""
}

func envInt(name string, def int) int {
	if v := os.Getenv(name); v != "" {
		if n, err := strconv.Atoi(v); err == nil {
			return n
		}
	}
	return def
}

func envInt64(name string, def int64) int64 {
	if v := os.Getenv(name); v != "" {
		if n, err := strconv.ParseInt(v, 10, 64); err == nil {
			return n
		}
	}
	return def
}

func Load() Config {
	return Config{
		Port:           envInt("PORT", 8080),
		DSN:            envStr("WS_DSN", "postgres://wind_app:wind_app@localhost:5432/windstation"),
		TicketsDSN:     envStr("WS_TICKETS_DSN", "postgres://wind_tickets:wind_tickets@localhost:5432/windstation"),
		SetupDSN:       envStr("WS_SETUP_DSN", "postgres://wind:wind@localhost:5432/windstation"),
		BillingDSN:     envStr("WS_BILLING_DSN", "postgres://wind_pay:wind_pay@localhost:5432/windstation"),
		LogsDSN:        envStr("WS_LOGS_DSN", "postgres://wind_logs:wind_logs@localhost:5432/windstation"),
		AdminUser:      envStr("WS_ADMIN_USER", ""),
		AdminPassword:  envSecret("WS_ADMIN_PASSWORD"),
		TTLSeconds:     envInt("WS_TTL", 2400),
		LoginFailTTL:   envInt("WS_LOGIN_FAIL_TTL", 86400),
		ChatCost:       envInt64("WS_CHAT_COST", 150),
		AttachmentsDir: envStr("WS_ATTACHMENTS_DIR", "/var/lib/wind-station/attachments"),
		CacheTTL:       envInt("WS_CACHE_TTL", 3600),
		ChatGRPC:       envStr("WS_CHAT_GRPC", "localhost:8083"),
		S3Endpoint:     envStr("WS_S3_ENDPOINT", "localhost:9000"),
		S3Key:          envStr("WS_S3_KEY", "wind"),
		S3Secret:       envStr("WS_S3_SECRET", "wind-storage-1"),
		S3Bucket:       envStr("WS_S3_BUCKET", "wind-uploads"),
		InternalSecret: envSecret("WS_INTERNAL_SECRET"),
		APIURL:         envStr("WS_API_URL", "http://localhost:8080"),
		MongoURI:       envStr("WS_MONGO_URI", "mongodb://localhost:27017"),
		RedisAddr:      envStr("WS_REDIS_ADDR", "localhost:6379"),
		RedisPass:      envStr("WS_REDIS_PASS", ""),
		GRPCPort:       envInt("WS_GRPC_PORT", 8083),
		WSPort:         envInt("WS_WS_PORT", 8080),
	}
}
