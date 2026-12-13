(ns ^{:clients #{:cljs}} rebel-integration.cljs-test
  "What differs in the Node-backed ClojureScript REPL."
  (:require
   [clojure.test :refer [deftest is]]
   [rebel-integration.terminal
    :refer [alive? at-prompt? editing? enter! eval! press! shows?
            shows-line? style-of type! wait-for with-repl]]))

(deftest startup-shows-the-clojurescript-version
  (with-repl [r]
    (is (shows? r #"(?m)^ClojureScript \d+\.\d+"))))

(deftest javascript-interop
  (with-repl [r]
    (eval! r "(js/Math.max 1 2)" "2")
    (eval! r "(.toUpperCase (str :abc))" "\":ABC\"")))

(deftest javascript-errors
  (with-repl [r]
    (enter! r "(throw (js/Error. \"boom\"))")
    (wait-for r "the error" #(and (shows-line? % "boom") (at-prompt? %)))
    (eval! r "(+ 40 2)" "42")))

(deftest undeclared-vars-warn
  (with-repl [r]
    (enter! r "nosuch")
    (wait-for r "a compiler warning"
              #(and (shows? % "Use of undeclared Var cljs.user/nosuch") (at-prompt? %)))))

(deftest completion-of-a-namespace
  (with-repl [r]
    (type! r "(require 'clojure.str")
    (press! r :tab)
    (wait-for r "the namespace" #(editing? % "(require 'clojure.string"))))

(deftest completion-of-a-macro
  (with-repl [r]
    (type! r "(when-fir")
    (press! r :tab)
    (wait-for r "the macro" #(editing? % "(when-first"))))

(deftest docs-link-to-the-clojurescript-api
  (with-repl [r]
    (type! r "(reductions")
    (press! r :ctrl-x :ctrl-d)
    (wait-for r "the link" #(shows-line? % "http://cljs.github.io/api/cljs.core/reductions"))))

(deftest output-from-a-timer
  (with-repl [r]
    (enter! r "(do (js/setTimeout #(println \"from-timer\") 1000) :launched)")
    (wait-for r "the next prompt" #(and (shows-line? % ":launched") (at-prompt? %)))
    (type! r "(inc 1")
    (wait-for r "output above an intact line"
              #(and (shows-line? % "from-timer") (editing? % "(inc 1")))))

(deftest color-theme-from-the-config-file
  (with-repl [r {:config {:color-theme :light-screen-theme}}]
    (type! r "(defn foo")
    (wait-for r "the light theme" #(= "a0a" (:fg (style-of % "defn foo"))))))

(deftest quitting
  (with-repl [r]
    (type! r ":cljs/q")
    (press! r :tab)
    (wait-for r "the completed command" #(editing? % ":cljs/quit"))
    (press! r :enter)
    (wait-for r "the process to exit" #(not (alive? %))))
  (with-repl [r]
    (press! r :ctrl-d)
    (wait-for r "the process to exit" #(not (alive? %)))))
