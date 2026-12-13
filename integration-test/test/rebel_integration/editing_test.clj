;; line editing is the same code in every client, and cljs is slow to start
(ns ^{:clients #{:clojure :nrepl}} rebel-integration.editing-test
  (:require
   [clojure.test :refer [deftest]]
   [rebel-integration.terminal
    :refer [alive? at-prompt? editing? enter! eval! press! resize! shows? shows-line? type!
            wait-for with-repl]]))

(deftest moving-and-inserting
  (with-repl [r]
    (type! r "+ 1 2")
    (press! r :ctrl-a)
    (type! r "(")
    (press! r :ctrl-e)
    (type! r "3)")
    (wait-for r "text at both ends" #(editing? % "(+ 1 23)"))
    (press! r :left :left)
    (type! r " ")
    (wait-for r "text in the middle" #(editing? % "(+ 1 2 3)"))
    (press! r :ctrl-e :enter)
    (wait-for r "the result" #(and (shows-line? % "6") (at-prompt? %)))))

(deftest deleting-killing-and-yanking
  (with-repl [r]
    (type! r "alpha beta gammaa")
    (press! r :backspace)
    (wait-for r "a deleted character" #(editing? % "alpha beta gamma"))
    (press! r :alt-b :ctrl-k)
    (wait-for r "the last word to be killed" #(editing? % "alpha beta"))
    (press! r :ctrl-a :ctrl-y)
    (wait-for r "it to be yanked at the start" #(editing? % "gammaalpha beta"))))

(deftest undo
  (with-repl [r]
    (type! r "keep this")
    (press! r :ctrl-a :ctrl-k)
    (wait-for r "an empty line" at-prompt?)
    (press! r :undo)
    (wait-for r "the text to come back" #(editing? % "keep this"))))

(deftest enter-evaluates-only-balanced-forms
  (with-repl [r]
    (enter! r "(str \"a")
    (wait-for r "a continuation inside the string" #(shows? % "#_=>"))
    (enter! r "b\")")
    (wait-for r "the string with its newline" #(and (shows-line? % "\"a\\nb\"") (at-prompt? %)))))

(deftest indentation-follows-nesting
  (with-repl [r]
    (enter! r "(defn f [x]")
    (wait-for r "a second line" #(shows? % "#_=>"))
    (enter! r "(if x")
    (wait-for r "a third line" #(shows? % #"(?s)#_=>.*#_=>"))
    (enter! r ":yes :no))")
    (wait-for r "each line indented under its parent"
              #(shows? % "user=> (defn f [x]\n  #_=>   (if x\n  #_=>     :yes :no))"))
    (wait-for r "the var" #(and (shows-line? % "#'user/f") (at-prompt? %)))))

(deftest tab-reindents-the-line
  (with-repl [r]
    (enter! r "(let [a 1]")
    (wait-for r "a second line" #(shows? % "#_=>"))
    (type! r "     ")
    (press! r :tab)
    (type! r "a)")
    (wait-for r "the standard indent" #(shows? % #"(?m)^  #_=>   a\)$"))))

(deftest pasting-a-multiline-form
  (with-repl [r]
    (type! r "\u001b[200~(let [x 5]\n  (* x x))\u001b[201~")
    (wait-for r "the form, not yet evaluated"
              #(shows? % "user=> (let [x 5]\n  #_=>   (* x x))"))
    (press! r :enter)
    (wait-for r "the result" #(and (shows-line? % "25") (at-prompt? %)))))

(deftest forcing-an-unbalanced-line
  (with-repl [r]
    (type! r "(+ 1 2")
    (press! r :ctrl-x :enter)
    (wait-for r "a reader error" #(and (shows? % "EOF while reading") (at-prompt? %)))))

(deftest ctrl-d-deletes-or-exits
  (with-repl [r]
    (type! r "abc")
    (press! r :ctrl-a :ctrl-d)
    (wait-for r "a deleted character" #(editing? % "bc"))
    (press! r :ctrl-k :ctrl-d)
    (wait-for r "the process to exit" #(not (alive? %)))))

(deftest resizing-the-window
  (with-repl [r]
    (type! r "(str 1")
    (wait-for r "the text" #(editing? % "(str 1"))
    (resize! r {:rows 20 :cols 60})
    (type! r " 2")
    (wait-for r "the line to survive" #(editing? % "(str 1 2"))
    (type! r ")")
    (press! r :enter)
    (wait-for r "the result" #(and (shows-line? % "\"12\"") (at-prompt? %)))
    (eval! r "(+ 40 2)" "42")))
