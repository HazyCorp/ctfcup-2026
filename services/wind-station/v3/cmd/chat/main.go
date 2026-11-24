package main

import (
	"fmt"
	"log"
	"net"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"

	"google.golang.org/grpc"

	"windstation/gen/chatpb"
	"windstation/internal/chatsrv"
	"windstation/internal/config"
)

func main() {
	cfg := config.Load()
	st, err := chatsrv.OpenStore(cfg.MongoURI)
	if err != nil {
		log.Fatal(err)
	}
	cache := chatsrv.OpenCache(cfg.RedisAddr, cfg.RedisPass, cfg.CacheTTL)
	svc := chatsrv.NewService(st, cache)

	lis, err := net.Listen("tcp", fmt.Sprintf("0.0.0.0:%d", cfg.GRPCPort))
	if err != nil {
		log.Fatal(err)
	}
	grpcServer := grpc.NewServer(
		grpc.ChainUnaryInterceptor(chatsrv.InternalAuth(cfg.InternalSecret)),
	)
	chatpb.RegisterChatServiceServer(grpcServer, svc)
	go func() {
		if err := grpcServer.Serve(lis); err != nil {
			log.Fatal(err)
		}
	}()

	httpSrv := &http.Server{
		Addr:              fmt.Sprintf(":%d", cfg.WSPort),
		Handler:           chatsrv.NewHTTP(svc, cfg.APIURL, cfg.InternalSecret),
		ReadHeaderTimeout: 5 * time.Second,
	}
	go st.RunCleaner(cfg.TTLSeconds)
	go func() {
		if err := httpSrv.ListenAndServe(); err != nil {
			log.Fatal(err)
		}
	}()

	sig := make(chan os.Signal, 1)
	signal.Notify(sig, syscall.SIGTERM, syscall.SIGINT)
	<-sig
	grpcServer.GracefulStop()
}
