(ns rebel-integration.evaluation-test
  (:require
   [clojure.test :refer [deftest is]]
   [rebel-integration.terminal
    :refer [answer-read-line! at-prompt? prompt enter! eval! screen-lines shows? shows-line? style-of wait-for
            with-repl]]))

(deftest results-are-highlighted
  (with-repl [r]
    (eval! r "(hash-map :a (str \\x))" "{:a \"x\"}")
    (is (= {:fg "da8" :bold? true} (style-of r "\"x\"")))
    (is (= {:fg "ad5" :bold? true} (style-of r ":a \"x\"")))))

(deftest several-forms-on-one-line
  (with-repl [r]
    (enter! r "1 2 3")
    (wait-for r "each result" #(= ["1" "2" "3" (prompt)] (take-last 4 (screen-lines %))))))

(deftest ^{:clients #{:clojure :nrepl}} errors-and-star-e
  (with-repl [r]
    (enter! r "(/ 1 0)")
    (wait-for r "the error" #(and (shows? % "Divide by zero") (at-prompt? %)))
    (eval! r "(class *e)" "java.lang.ArithmeticException")))

(deftest previous-results
  (with-repl [r]
    (eval! r "(+ 40 2)" "42")
    (eval! r "(inc *1)" "43")))

(deftest ^{:clients #{:clojure :nrepl}} reading-from-standard-input
  (with-repl [r]
    (enter! r "(do (println \"ready\") (read-line))")
    (wait-for r "evaluation to start" #(shows-line? % "ready"))
    (answer-read-line! r)
    (wait-for r "the line as a string" #(and (shows? % #"(?m)^\"x+\"$") (at-prompt? %)))))

(deftest changing-namespace-changes-the-prompt
  (with-repl [r]
    (enter! r "(in-ns 'clojure.string)")
    (wait-for r "the new prompt" #(= "clojure.string=>" (peek (screen-lines %))))))
