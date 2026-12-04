package store

type User struct {
	ID       int64   `gorm:"primaryKey;autoIncrement"`
	Username string  `gorm:"type:text;not null;unique"`
	PassHash string  `gorm:"column:pass_hash;type:text;not null"`
	Salt     string  `gorm:"type:text;not null"`
	Context  string  `gorm:"type:text;not null;default:''"`
	IsAdmin  bool    `gorm:"not null;default:false"`
	Created  float64 `gorm:"type:double precision;not null;default:0"`
}

type Session struct {
	Token   string  `gorm:"primaryKey;type:text"`
	UserID  int64   `gorm:"column:user_id;not null"`
	Created float64 `gorm:"type:double precision;not null;default:0"`
}

func (Session) TableName() string { return "sessions" }

type Observation struct {
	ID            int64   `gorm:"primaryKey;autoIncrement"`
	UserID        int64   `gorm:"column:user_id;not null"`
	City          string  `gorm:"type:text;not null;default:''"`
	Temperature   float64 `gorm:"type:double precision;not null;default:0"`
	WindSpeed     float64 `gorm:"column:wind_speed;type:double precision;not null;default:0"`
	Pressure      float64 `gorm:"type:double precision;not null;default:0"`
	Humidity      float64 `gorm:"type:double precision;not null;default:0"`
	Precipitation float64 `gorm:"type:double precision;not null;default:0"`
	Created       float64 `gorm:"type:double precision;not null;default:0"`
}

func (Observation) TableName() string { return "observations" }

type Upload struct {
	ID          string  `gorm:"primaryKey;type:text"`
	UserID      int64   `gorm:"column:user_id;not null"`
	Name        string  `gorm:"type:text;not null;default:''"`
	ContentType string  `gorm:"column:content_type;type:text;not null;default:'application/octet-stream'"`
	Created     float64 `gorm:"type:double precision;not null;default:0"`
}

func (Upload) TableName() string { return "uploads" }

type Ticket struct {
	ID      int64   `gorm:"primaryKey;autoIncrement"`
	UserID  int64   `gorm:"column:user_id;not null"`
	Text    string  `gorm:"type:text;not null"`
	Created float64 `gorm:"type:double precision;not null;default:0"`
}

func (Ticket) TableName() string { return "tickets" }

type TicketReply struct {
	ID       int64   `gorm:"primaryKey;autoIncrement"`
	TicketID int64   `gorm:"column:ticket_id;not null"`
	Text     string  `gorm:"type:text;not null"`
	Created  float64 `gorm:"type:double precision;not null;default:0"`
}

func (TicketReply) TableName() string { return "ticket_replies" }

type Template struct {
	ID      int64   `gorm:"primaryKey;autoIncrement"`
	UserID  int64   `gorm:"column:user_id;not null"`
	Text    string  `gorm:"type:text;not null"`
	Created float64 `gorm:"type:double precision;not null;default:0"`
}

func (Template) TableName() string { return "templates" }

func Models() []any {
	return []any{&User{}, &Session{}, &Observation{}, &Upload{}, &Ticket{}, &TicketReply{}, &Template{}}
}

var constraints = []string{
	`DO $$ BEGIN
		ALTER TABLE sessions ADD CONSTRAINT sessions_user_id_fkey
			FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;
	EXCEPTION WHEN duplicate_object THEN NULL; END $$`,
	`DO $$ BEGIN
		ALTER TABLE observations ADD CONSTRAINT observations_user_id_fkey
			FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;
	EXCEPTION WHEN duplicate_object THEN NULL; END $$`,
	`DO $$ BEGIN
		ALTER TABLE uploads ADD CONSTRAINT uploads_user_id_fkey
			FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;
	EXCEPTION WHEN duplicate_object THEN NULL; END $$`,
	`DO $$ BEGIN
		ALTER TABLE templates ADD CONSTRAINT templates_user_id_fkey
			FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;
	EXCEPTION WHEN duplicate_object THEN NULL; END $$`,
}

var roleSetup = []string{
	`DO $$ BEGIN CREATE ROLE wind_app LOGIN PASSWORD 'wind_app'; EXCEPTION WHEN duplicate_object THEN NULL; END $$`,
	`DO $$ BEGIN CREATE ROLE wind_tickets LOGIN PASSWORD 'wind_tickets'; EXCEPTION WHEN duplicate_object THEN NULL; END $$`,
	`GRANT SELECT, INSERT, UPDATE, DELETE ON users, sessions, observations, uploads, templates TO wind_app`,
	`GRANT USAGE, SELECT ON SEQUENCE users_id_seq, observations_id_seq, templates_id_seq TO wind_app`,
	`GRANT SELECT, INSERT ON tickets, ticket_replies TO wind_tickets`,
	`GRANT USAGE, SELECT ON SEQUENCE tickets_id_seq, ticket_replies_id_seq TO wind_tickets`,
}
