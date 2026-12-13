(ns rebel-integration.inspection-test
  "Looking things up without leaving the line: eldoc, docs, source, apropos and
  inline evaluation."
  (:require
   [clojure.test :refer [deftest is]]
   [rebel-integration.terminal
    :refer [core-var editing? eval! press! prompt screen-lines shows? shows-line? style-of type!
            user-var wait-for with-repl]]))

(deftest eldoc-of-a-user-function
  (with-repl [r]
    (eval! r "(defn greet [person & more] person)" (str "#'" (user-var "greet")))
    (type! r "(greet ")
    (wait-for r "its arglist" #(shows-line? % (str (user-var "greet") ": ([person & more])")))))

(deftest eldoc-goes-away
  (with-repl [r]
    (type! r "(map ")
    (wait-for r "eldoc" #(shows? % (str (core-var "map") ":")))
    (type! r "inc")
    (wait-for r "eldoc to clear" #(and (editing? % "(map inc") (not (shows? % (str (core-var "map") ":")))))))

(deftest docs-show-a-link-and-arglists
  (with-repl [r]
    (type! r "(some?")
    (press! r :ctrl-x :ctrl-d)
    (wait-for r "the docs" #(and (shows? % #"(?m)^https?://.*core/some")
                                 (shows-line? % (core-var "some?"))
                                 (shows-line? % "([x])")
                                 (shows? % "Returns true if x is not nil, false otherwise.")))
    (is (editing? r "(some?"))))

(deftest docs-of-a-user-function
  (with-repl [r]
    (eval! r "(defn greet \"Says hello.\" [person] person)" (str "#'" (user-var "greet")))
    (type! r "(greet")
    (press! r :ctrl-x :ctrl-d)
    (wait-for r "the docs" #(shows? % "  Says hello."))))

(deftest docs-of-an-unknown-symbol
  (with-repl [r]
    (type! r "(nosuchthing")
    (press! r :ctrl-x :ctrl-d)
    (type! r "x")
    (wait-for r "the line to accept typing" #(editing? % "(nosuchthingx"))
    (is (= (str (prompt) " (nosuchthingx") (peek (screen-lines r))) "nothing is displayed")))

(deftest source-of-a-function
  (with-repl [r]
    (type! r "(some?")
    (press! r :ctrl-x :ctrl-s)
    (wait-for r "the source" #(and (shows-line? % (str (core-var "some?") ": ([x])"))
                                   (shows? % #"(?m)^\(defn .*some\?$")
                                   (shows-line? % "  [x] (not (nil? x)))")))
    (is (= {:fg "0af" :bold? true} (style-of r "defn ")) "source is highlighted")))

(deftest ^{:clients #{:clojure :nrepl}} long-source-scrolls
  (with-repl [r {:size {:rows 20 :cols 100}}]
    (type! r "(defn")
    (press! r :ctrl-x :ctrl-s)
    (wait-for r "the first page" #(and (shows? % "-- SCROLL WITH ARROW KEYS --")
                                       (shows-line? % "(def")))
    (press! r :down :down)
    (wait-for r "the page to move" #(and (shows? % "-- SCROLL WITH ARROW KEYS --")
                                         (not (shows-line? % "(def"))))
    (press! r :up :up)
    (wait-for r "the first page again" #(shows-line? % "(def"))
    (type! r "q")
    (wait-for r "the pager to close" #(not (shows? % "SCROLL WITH ARROW KEYS")))
    (type! r " x")
    (wait-for r "typing to go back to the line, without the q" #(editing? % "(defn x"))))

(deftest apropos-lists-matches-with-namespaces
  (with-repl [r]
    (type! r "(redu")
    (press! r :ctrl-x :ctrl-a)
    (wait-for r "the matches" #(and (shows-line? % "Apropos for: redu")
                                    (shows? % #"reduce-kv +(clojure|cljs)\.core ")
                                    (shows? % #"kv-reduce +(clojure|cljs)\.core")))
    (is (= "0df" (:fg (style-of r "reduce-kv"))) "the matching part is highlighted")))

(deftest ^{:clients #{:clojure :nrepl}} inline-eval-of-the-form-before-the-cursor
  (with-repl [r]
    (type! r "(+ 1 (* 2 3)")
    (press! r :ctrl-x :ctrl-e)
    (wait-for r "the inner result" #(shows-line? % "#_=> 6"))
    (is (editing? r "(+ 1 (* 2 3)"))))

(deftest ^{:clients #{:clojure :nrepl}} inline-eval-shows-output
  (with-repl [r]
    (type! r "(do (println \"hey\") 5)")
    (press! r :ctrl-x :ctrl-e)
    (wait-for r "output and result" #(and (shows-line? % "hey") (shows-line? % "#_=> 5")))))

(deftest ^{:clients #{:clojure :nrepl}} inline-eval-shows-errors
  (with-repl [r]
    (type! r "(/ 1 0)")
    (press! r :ctrl-x :ctrl-e)
    (wait-for r "the error" #(and (shows? % "=>!! ") (shows? % "Divide by zero")) 3000)))
