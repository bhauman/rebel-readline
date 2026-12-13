(ns ^{:only-client :nrepl} rebel-integration.nrepl-test
  "What only the nREPL client does. The other namespaces run against it too."
  (:require
   [clojure.java.io :as io]
   [clojure.test :refer [deftest is]]
   [rebel-integration.server :refer [stop! with-server]]
   [rebel-integration.terminal
    :refer [*client* alive? answer-read-line! at-prompt? call-with-temp-dir enter! eval! press!
            screen-lines screen-text shows? shows-line? start-repl! stop-repl!
            wait-for wait-until with-repl]]))

(defn- without-port-argument [client]
  (dissoc client :args))

(defn- output-of-failed-start
  "Returns the screen of a client that should exit without showing a prompt."
  [options]
  (call-with-temp-dir
   (fn [dir]
     (let [repl (start-repl! (assoc options :dir dir))]
       (try
         (is (wait-until repl (complement alive?) 60000) "the client exits")
         ;; gives the last output time to reach the screen
         (wait-until repl #(shows? % #"\S") 1000)
         (screen-text repl)
         (finally (stop-repl! repl)))))))

(deftest connecting-through-a-port-file
  (binding [*client* (without-port-argument *client*)]
    (call-with-temp-dir
     (fn [dir]
       (spit (io/file dir ".nrepl-port") (:port *client*))
       (with-repl [r {:dir dir}]
         (eval! r "(+ 40 2)" "42"))))
    (call-with-temp-dir
     (fn [dir]
       (spit (io/file dir "other-port") (:port *client*))
       (with-repl [r {:dir dir :args ["--port-file" (str (io/file dir "other-port"))]}]
         (eval! r "(+ 40 2)" "42"))))))

(deftest connecting-with-a-port-from-the-config-file
  (binding [*client* (without-port-argument *client*)]
    (with-repl [r {:config {:port (:port *client*)}}]
      (eval! r "(+ 40 2)" "42"))))

(deftest starting-without-a-port
  (binding [*client* (without-port-argument *client*)]
    (is (re-find #"Must supply an nREPL port" (output-of-failed-start {})))))

(deftest starting-without-a-server
  (binding [*client* (assoc *client* :args ["--port" "1"])]
    (is (re-find #"Connection refused" (output-of-failed-start {})))))

(deftest definitions-live-on-the-server
  (with-repl [first-client]
    (eval! first-client "(def shared-between-clients 42)" "#'user/shared-between-clients")
    (eval! first-client ":only-here" ":only-here")
    (with-repl [second-client]
      (eval! second-client "shared-between-clients" "42")
      (eval! second-client "*2" "nil"))
    (eval! first-client "(identity *1)" ":only-here")))

(deftest output-streams-during-evaluation
  (with-repl [r]
    (enter! r "(do (println \"on-out\") (binding [*out* *err*] (println \"on-err\")) (read-line))")
    (wait-for r "output before the evaluation ends"
              #(and (shows-line? % "on-out") (shows-line? % "on-err")))
    (is (not (at-prompt? r)))
    (answer-read-line! r)
    (wait-for r "the result" #(and (shows? % #"(?m)^\"x+\"$") (at-prompt? %)))
    (is (= 1 (count (filter #{"on-out"} (screen-lines r)))) "output is printed once")))

(deftest no-background-print-flag
  (with-repl [r {:args ["--no-background-print"]}]
    (enter! r "(do (println \"foreground\") (def late (future (Thread/sleep 300) (println \"background\") :finished)))")
    (wait-for r "foreground output" #(and (shows-line? % "foreground") (at-prompt? %)))
    (eval! r "(deref late)" ":finished")
    (is (not (shows-line? r "background")))))

(deftest toggling-background-print
  (with-repl [r]
    (eval! r ":repl/toggle-background-print" "Background printing off!")
    (enter! r "(do (println \"foreground\") (def late (future (Thread/sleep 300) (println \"background\") :finished)))")
    (wait-for r "foreground output" #(and (shows-line? % "foreground") (at-prompt? %)))
    (is (= 1 (count (filter #{"foreground"} (screen-lines r)))) "output is printed once")
    (eval! r "(deref late)" ":finished")
    (is (not (shows-line? r "background")))
    (eval! r ":repl/toggle-background-print" "Background printing on!")
    (enter! r "(do (future (Thread/sleep 300) (println \"back again\")) :launched)")
    (wait-for r "background output" #(shows-line? % "back again"))))

(deftest interrupting-a-busy-loop
  (with-repl [r]
    (enter! r "(do (println \"started\") (loop [] (recur)))")
    (wait-for r "evaluation to start" #(shows-line? % "started"))
    (press! r :ctrl-c)
    ;; the server waits 5 seconds before it resorts to stopping the thread
    (wait-for r "a new prompt" at-prompt? 15000)
    (eval! r "(+ 40 2)" "42")))

(deftest losing-the-server
  (with-server [server]
    (binding [*client* (assoc *client* :args ["--port" (str (:port server))])]
      (with-repl [r]
        (eval! r "(+ 40 2)" "42")
        (stop! server)
        (wait-for r "a message" #(shows? % "lost its connection to the nREPL server"))
        (enter! r "(+ 1 2)")
        (wait-for r "the client to exit" #(not (alive? %)))))))
