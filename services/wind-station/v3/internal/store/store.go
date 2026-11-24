package store

import (
	"database/sql"
	"errors"
	"log"
	"time"

	"gorm.io/driver/postgres"
	"gorm.io/gorm"
	gormlogger "gorm.io/gorm/logger"

	"windstation/internal/sec"
)

var gormConfig = &gorm.Config{
	TranslateError: true,
	Logger:         gormlogger.Default.LogMode(gormlogger.Silent),
}

func Open(dsn string) (*gorm.DB, error) {
	var db *gorm.DB
	var err error
	for i := 0; i < 60; i++ {
		db, err = gorm.Open(postgres.Open(dsn), gormConfig)
		if err == nil {
			var inner *sql.DB
			inner, err = db.DB()
			if err == nil {
				inner.SetMaxOpenConns(8)
				err = inner.Ping()
			}
			if err == nil {
				return db, nil
			}
		}
		time.Sleep(2 * time.Second)
	}
	return nil, err
}

func Setup(setupDSN string) error {
	db, err := Open(setupDSN)
	if err != nil {
		return err
	}
	if err := db.AutoMigrate(Models()...); err != nil {
		return err
	}
	for _, stmt := range append(append([]string{}, constraints...), roleSetup...) {
		if err := db.Exec(stmt).Error; err != nil {
			return err
		}
	}
	return nil
}

func SeedAdmin(db *gorm.DB, user, password string) error {
	if user == "" || password == "" {
		return nil
	}
	var found User
	err := db.Select("id", "is_admin").Where("username = ?", user).Take(&found).Error
	if errors.Is(err, gorm.ErrRecordNotFound) {
		salt := sec.NewSalt()
		return db.Create(&User{
			Username: user,
			PassHash: sec.HashPassword(password, salt),
			Salt:     salt,
			Context:  sec.NewContext(),
			IsAdmin:  true,
			Created:  float64(time.Now().Unix()),
		}).Error
	}
	if err != nil {
		return err
	}
	if !found.IsAdmin {
		return db.Model(&User{}).Where("id = ?", found.ID).UpdateColumn("is_admin", true).Error
	}
	return nil
}

func IsUnique(err error) bool {
	return errors.Is(err, gorm.ErrDuplicatedKey)
}

func LogSetupError(err error) {
	log.Fatal(err)
}
