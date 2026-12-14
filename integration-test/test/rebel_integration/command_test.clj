(ns rebel-integration.command-test
  "The :repl/ commands."
  (:require
   [clojure.test :refer [deftest is]]
   [rebel-integration.terminal
    :refer [at-prompt? cancel-line! core-var editing? enter! eval! press! shows? shows-form? shows-line?
            style-of type! wait-for with-repl]]))

(deftest help-lists-every-command
  (with-repl [r {:size {:rows 80 :cols 100}}]
    (enter! r ":repl/help")
    (wait-for r "the help" #(and (shows-line? % "Available Commands:")
                                 (shows? % "Toggle the automatic indenting")
                                 (at-prompt? %)))
    (doseq [command ["help" "key-bindings" "quit" "set-color-theme" "set-key-map" "toggle-color"
                     "toggle-completion" "toggle-eldoc" "toggle-highlight" "toggle-indent"]]
      (is (shows-line? r (str " :repl/" command))))))

(deftest searching-key-bindings
  (with-repl [r]
    (enter! r ":repl/key-bindings clojure-doc")
    (wait-for r "the binding" #(and (shows-line? % "Current key map: :emacs")
                                    (shows? % #"\"\^X\^D\" +clojure-doc-at-point")
                                    (at-prompt? %)))))

(deftest unknown-command
  (with-repl [r]
    (eval! r ":repl/nope" "No command :repl/nope found.")))

(deftest toggling-eldoc
  (with-repl [r]
    (eval! r ":repl/toggle-eldoc" "Eldoc off!")
    (type! r "(map x")
    (wait-for r "the text" #(editing? % "(map x"))
    (is (not (shows? r (core-var "map"))))
    (cancel-line! r)
    (eval! r ":repl/toggle-eldoc" "Eldoc on!")
    (type! r "(map ")
    (wait-for r "eldoc" #(shows? % (str (core-var "map") ":")))))

(deftest toggling-completion
  (with-repl [r]
    (eval! r ":repl/toggle-completion" "Completion off!")
    (type! r "(reduce-k")
    (press! r :tab)
    (type! r "x")
    (wait-for r "the uncompleted text" #(editing? % "(reduce-kx"))))

(deftest toggling-highlight
  (with-repl [r]
    (eval! r ":repl/toggle-highlight" "Highlighting off!")
    (type! r "(defn foo")
    (wait-for r "plain text" #(= {:fg nil :bold? false} (style-of % "defn foo")))))

(deftest toggling-indent
  (with-repl [r]
    (eval! r ":repl/toggle-indent" "Indenting off!")
    (enter! r "(let [a 1]")
    (wait-for r "a second line" #(shows? % "#_=>"))
    (type! r "a)")
    (wait-for r "no indent" #(shows-form? % "(let [a 1]" "a)"))))

(deftest changing-the-color-theme
  (with-repl [r]
    (enter! r ":repl/set-color-theme :light-screen-theme")
    (wait-for r "a prompt" at-prompt?)
    (type! r "(defn foo")
    ;; color 127
    (wait-for r "the light theme's core form" #(= "a0a" (:fg (style-of % "defn foo"))))
    (cancel-line! r)
    (enter! r ":repl/set-color-theme :nope")
    (wait-for r "the valid themes" #(shows? % ":nope is not a known color theme"))))

(deftest switching-to-vi-keys
  (with-repl [r]
    (eval! r ":repl/set-key-map :viins" "Changed key map to :viins")
    (type! r "(inc 41)")
    (press! r :escape)
    ;; "0" moves to the start of the line and "x" deletes, but only in command mode
    (type! r "0x")
    (wait-for r "a vi command to run" #(editing? % "inc 41)"))))
