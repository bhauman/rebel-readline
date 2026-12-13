(ns rebel-integration.smoke-test
  "One quick check per major feature."
  (:require
   [clojure.test :refer [deftest is]]
   [rebel-integration.terminal
    :refer [at-prompt? core-var editing? enter! press! shows? shows-form? shows-line? style-of type!
            wait-for with-repl]])
  (:import
   [com.pty4j PtyProcess]))

(deftest startup-and-eval
  (with-repl [r]
    (is (shows? r "[Rebel readline] Type :repl/help for online help info"))
    (enter! r "(+ 40 2)")
    (wait-for r "the result" #(and (shows-line? % "42") (at-prompt? %)))))

(deftest eldoc
  (with-repl [r]
    (type! r "(map ")
    (wait-for r "the arglist of map" #(shows? % (str (core-var "map") ": ([f]")))))

(deftest syntax-highlighting
  (with-repl [r]
    (type! r "(defn foo [] (str \"bar\"")
    ;; colors 39, 178 and 180 of the dark theme
    (wait-for r "defn as a core form" #(= {:fg "0af" :bold? true} (style-of % "defn foo")))
    (wait-for r "foo as a function name" #(= {:fg "da0" :bold? true} (style-of % "foo []")))
    (wait-for r "a string" #(= {:fg "da8" :bold? true} (style-of % "\"bar")))))

(deftest multiline-editing
  (with-repl [r]
    (enter! r "(let [a 1]")
    (wait-for r "the secondary prompt" #(shows? % "#_=>"))
    (enter! r "(str a :done))")
    (wait-for r "an indented second line" #(shows-form? % "(let [a 1]" "  (str a :done))"))
    (wait-for r "the result" #(and (shows-line? % "\"1:done\"") (at-prompt? %)))))

(deftest completion-of-a-unique-prefix
  (with-repl [r]
    (type! r "(reduce-k")
    (press! r :tab)
    (wait-for r "reduce-kv" #(editing? % "(reduce-kv"))))

(deftest completion-menu
  (with-repl [r]
    (type! r "(redu")
    (press! r :tab)
    (wait-for r "all the candidates"
              #(every? (partial shows? %) ["reduced?" "reduce-kv" "reductions"]))))

(deftest documentation-at-point
  (with-repl [r]
    (type! r "(reductions")
    (press! r :ctrl-x :ctrl-d)
    (wait-for r "the docstring" #(shows? % "Returns a lazy seq of the intermediate values"))))

;; In ClojureScript, inline eval on Node always fails: the Node REPL only answers
;; the thread that started it.
(deftest ^{:clients #{:clojure :nrepl}} inline-eval
  (with-repl [r]
    (type! r "(* 6 111)")
    (press! r :ctrl-x :ctrl-e)
    (wait-for r "the inline result" #(shows? % "#_=> 666"))
    (is (editing? r "(* 6 111)") "the line is still being edited")))

(deftest history
  (with-repl [r]
    (enter! r "(let [a 1]")
    (wait-for r "the secondary prompt" #(shows? % "#_=>"))
    (enter! r "(str a :done))")
    (wait-for r "the result" #(and (shows-line? % "\"1:done\"") (at-prompt? %)))
    (press! r :up)
    (wait-for r "the whole form again"
              #(and (not (at-prompt? %)) (shows? % #"(?s)\"1:done\"\n.*\(let \[a 1\]\n.*\(str a :done\)\)")))))

;; In ClojureScript, Ctrl-C also reaches the Node process and stops it, so the
;; next evaluation never finishes.
(deftest ^{:clients #{:clojure :nrepl}} ctrl-c-clears-the-line
  (with-repl [r]
    (dotimes [n 12]
      (let [text (str "(defn foo" n)]
        (type! r text)
        (wait-for r (str text " to be echoed") #(editing? % text))
        (press! r :ctrl-c)
        (wait-for r (str "a new prompt after Ctrl-C number " (inc n)) at-prompt?)))
    (enter! r "(+ 40 2)")
    (wait-for r "a working REPL" #(and (shows-line? % "42") (at-prompt? %)))))

(deftest ^{:clients #{:clojure :nrepl}} ctrl-c-interrupts-evaluation
  (with-repl [r]
    (enter! r "(do (println \"started\") (Thread/sleep 60000))")
    (wait-for r "evaluation to start" #(shows-line? % "started"))
    (press! r :ctrl-c)
    (wait-for r "an error and a new prompt" #(and (shows? % #"ThreadDeath|InterruptedException") (at-prompt? %)))
    (enter! r "(+ 40 2)")
    (wait-for r "a working REPL" #(and (shows-line? % "42") (at-prompt? %)))))

(deftest ^{:clients #{:clojure :nrepl}} background-output
  (with-repl [r]
    (enter! r "(do (future (Thread/sleep 1000) (println \"from-background\")) :launched)")
    (wait-for r "the next prompt" #(and (shows-line? % ":launched") (at-prompt? %)))
    (type! r "(inc 1")
    (wait-for r "output above an intact line"
              #(shows? % #"(?m)^from-background\nuser=> \(inc 1"))))

(deftest commands-and-quit
  (with-repl [r]
    (enter! r ":repl/toggle-eldoc")
    (wait-for r "the command's output" #(and (shows-line? % "Eldoc off!") (at-prompt? %)))
    (enter! r ":repl/quit")
    (wait-for r "the process to exit" #(not (.isAlive ^PtyProcess (:process %))))
    (is (shows-line? r "Bye!"))
    (is (zero? (.exitValue ^PtyProcess (:process r))))))
