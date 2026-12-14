(ns rebel-integration.server
  "Runs nREPL servers for the nREPL client to connect to."
  (:require
   [clojure.java.io :as io]
   [clojure.string :as string]
   [rebel-integration.target :as target]
   [rebel-integration.terminal :as terminal])
  (:import
   [java.util.concurrent TimeUnit]))

(defn- wait-for-port [^Process process dir]
  (let [port-file (io/file dir ".nrepl-port")]
    (loop [attempts 600]
      (or (when (.exists port-file)
            (parse-long (string/trim (slurp port-file))))
          (do
            (when (or (zero? attempts) (not (.isAlive process)))
              (throw (ex-info (str "The nREPL server did not start\n"
                                   (slurp (io/file dir "server.log")))
                              {})))
            (Thread/sleep 100)
            (recur (dec attempts)))))))

(defn start!
  "Starts an nREPL server on a free port, with a temporary home directory."
  []
  (let [dir (terminal/temp-dir)
        command ["java" (str "-Duser.home=" dir) "-Djdk.attach.allowAttachSelf"
                 "-cp" (target/server-classpath) "clojure.main" "-m" "nrepl.cmdline" "--port" "0"]
        builder (doto (ProcessBuilder. ^java.util.List command)
                  (.directory dir)
                  (.redirectErrorStream true)
                  (.redirectOutput (io/file dir "server.log")))
        _ (doto (.environment builder)
            (.clear)
            (.putAll (terminal/environment dir)))
        process (.start builder)]
    {:process process
     :dir dir
     :port (wait-for-port process dir)}))

(defn stop!
  "Stops the server. Stopping it again does nothing."
  [{:keys [^Process process dir]}]
  (.destroyForcibly process)
  (.waitFor process 10 TimeUnit/SECONDS)
  (when (.exists ^java.io.File dir)
    (terminal/delete-dir! dir)))

(defmacro with-server [[server] & body]
  `(let [started# (start!)
         ~server started#]
     (try ~@body (finally (stop! started#)))))
