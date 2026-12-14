;; the cljs main function takes no arguments
(ns ^{:clients #{:clojure :nrepl}} rebel-integration.config-test
  "Command line flags and rebel_readline.edn."
  (:require
   [clojure.test :refer [deftest is]]
   [rebel-integration.terminal
    :refer [editing? enter! press! screen-lines shows? style-of type! wait-for with-repl]]))

(deftest no-eldoc-flag
  (with-repl [r {:args ["--no-eldoc"]}]
    (type! r "(map x")
    (wait-for r "the text" #(editing? % "(map x"))
    (is (not (shows? r "clojure.core/map")))))

(deftest no-completion-flag
  (with-repl [r {:args ["--no-completion"]}]
    (type! r "(reduce-k")
    (press! r :tab)
    (type! r "x")
    (wait-for r "the uncompleted text" #(editing? % "(reduce-kx"))))

(deftest no-highlight-flag
  (with-repl [r {:args ["--no-highlight"]}]
    (type! r "(defn foo")
    (wait-for r "plain text" #(= {:fg nil :bold? false} (style-of % "defn foo")))))

(deftest no-indent-flag
  (with-repl [r {:args ["--no-indent"]}]
    (enter! r "(let [a 1]")
    (wait-for r "a second line" #(shows? % "#_=>"))
    (type! r "a)")
    (wait-for r "no indent" #(= "  #_=> a)" (peek (screen-lines %))))))

(deftest flags-win-over-the-config-file
  (with-repl [r {:args ["--color-theme" "light-screen-theme"]
                 :config {:color-theme :neutral-screen-theme}}]
    (type! r "(defn foo")
    (wait-for r "the light theme" #(= "a0a" (:fg (style-of % "defn foo"))))))

(deftest vi-keys-from-the-config-file
  (with-repl [r {:config {:key-map :viins}}]
    (type! r "(some?")
    (press! r :escape)
    (type! r "\\d")
    (wait-for r "docs from the vi binding" #(shows? % "Returns true if x is not nil"))))

(deftest custom-key-binding
  (with-repl [r {:config {:key-bindings {:emacs [["^T" :clojure-doc-at-point]]}}}]
    (type! r "(some?\u0014")
    (wait-for r "docs from the custom binding" #(shows? % "Returns true if x is not nil"))))
