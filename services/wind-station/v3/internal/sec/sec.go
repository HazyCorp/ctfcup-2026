package sec

import (
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/hex"

	"golang.org/x/crypto/pbkdf2"
)

const PBKDF2Iterations = 120000

func randomHex(n int) string {
	b := make([]byte, n)
	rand.Read(b)
	return hex.EncodeToString(b)
}

func NewSalt() string {
	return randomHex(16)
}

func NewToken() string {
	return randomHex(32)
}

func NewReceipt() string {
	return randomHex(16)
}

func NewID(prefix string) string {
	return prefix + "_" + randomHex(6)
}

func NewContext() string {
	return "wsc_" + randomHex(16)
}

func HashPassword(password, saltHex string) string {
	salt, err := hex.DecodeString(saltHex)
	if err != nil {
		salt = []byte(saltHex)
	}
	key := pbkdf2.Key([]byte(password), salt, PBKDF2Iterations, 32, sha256.New)
	return hex.EncodeToString(key)
}

func Equal(a, b string) bool {
	return subtle.ConstantTimeCompare([]byte(a), []byte(b)) == 1
}
