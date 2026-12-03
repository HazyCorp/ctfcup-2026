(ns build
  (:require [clojure.tools.build.api :as b]))
(def class-dir "target/classes")
(def basis (delay (b/create-basis {:project "deps.edn"})))
(defn uber
  [_]
  (b/delete {:path "target"})
  (b/copy-dir {:src-dirs ["src" "resources"] :target-dir class-dir})
  (b/javac {:src-dirs ["java"] :class-dir class-dir :basis @basis})
  (b/compile-clj {:basis @basis :src-dirs ["src"] :class-dir class-dir
                  :ns-compile '[portal.main portal.bootstrap portal.http
                    portal.auth.management portal.auth.integrations portal.files.service
                    portal.messaging.service portal.observability
                    portal.workflows.worker portal.messaging.outbox
                    portal.telemetry.ingest portal.telemetry.simulator]})
  (b/uber {:class-dir class-dir :uber-file "target/portal.jar" :basis @basis :main 'portal.main}))
