;; history is the same code in every client, and cljs is slow to start
(ns ^{:clients #{:clojure :nrepl}} rebel-integration.history-test
  (:require
   [clojure.java.io :as io]
   [clojure.test :refer [deftest is]]
   [rebel-integration.terminal
    :refer [at-prompt? call-with-temp-dir editing? eval! press! screen-lines shows? shows-line? type!
            wait-for with-repl]]))

(deftest moving-through-history
  (with-repl [r]
    (eval! r "(+ 1 10)" "11")
    (eval! r "(+ 2 20)" "22")
    (press! r :up)
    (wait-for r "the last entry" #(editing? % "(+ 2 20)"))
    (press! r :up)
    (wait-for r "the one before" #(editing? % "(+ 1 10)"))
    (press! r :down)
    (wait-for r "the last entry again" #(editing? % "(+ 2 20)"))))

(deftest repeated-entries-are-stored-once
  (with-repl [r]
    (eval! r "(+ 1 10)" "11")
    (eval! r "(+ 2 20)" "22")
    (eval! r "(+ 2 20)" "22")
    (press! r :up)
    (wait-for r "the last entry" #(editing? % "(+ 2 20)"))
    (press! r :up)
    (wait-for r "a different entry" #(editing? % "(+ 1 10)"))))

(deftest reverse-search
  (with-repl [r]
    (eval! r "(str :needle)" "\":needle\"")
    (eval! r "(+ 40 2)" "42")
    (press! r :ctrl-r)
    (wait-for r "the search prompt" #(shows? % "bck-i-search:"))
    (type! r "need")
    (wait-for r "the match" #(shows? % "user=> (str :needle)\nbck-i-search: need"))
    (press! r :ctrl-e)
    (wait-for r "the search to end" #(not (shows? % "bck-i-search")))
    (press! r :enter)
    (wait-for r "the match to run again"
              #(= ["user=> (str :needle)" "\":needle\"" "user=>"] (take-last 3 (screen-lines %))))))

(deftest enter-runs-a-search-match
  (doseq [key-map [:emacs :viins]]
    (with-repl [r {:config {:key-map key-map}}]
      (eval! r "(str :needle)" "\":needle\"")
      (eval! r "(+ 40 2)" "42")
      (press! r :ctrl-r)
      (type! r "need")
      (wait-for r "the match" #(shows? % "user=> (str :needle)\nbck-i-search: need"))
      (press! r :enter)
      (wait-for r (str "the match to run with " key-map " keys")
                #(= ["user=> (str :needle)" "\":needle\"" "user=>"]
                    (take-last 3 (screen-lines %)))))))

(deftest history-survives-a-restart
  (call-with-temp-dir
   (fn [dir]
     (with-repl [r {:dir dir}]
       (eval! r "(+ 40 2)" "42"))
     (is (.exists (io/file dir ".rebel_readline_history")))
     (with-repl [r {:dir dir}]
       (press! r :up)
       (wait-for r "the entry from the first session" #(editing? % "(+ 40 2)"))
       (press! r :enter)
       (wait-for r "the result" #(shows-line? % "42"))))))
