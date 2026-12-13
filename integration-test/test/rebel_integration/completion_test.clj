(ns rebel-integration.completion-test
  (:require
   [clojure.string :as string]
   [clojure.test :refer [deftest is]]
   [rebel-integration.terminal
    :refer [editing? enter! eval! press! prompt user-var screen-lines shows? type! wait-for with-repl]]))

(defn- completes [repl text expected]
  (type! repl text)
  (press! repl :tab)
  (wait-for repl (str text " to complete to " expected) #(editing? % expected)))

(deftest aliased-var
  (with-repl [r]
    (eval! r "(require '[clojure.string :as string])" "nil")
    (completes r "(string/trim-n" "(string/trim-newline")))

(deftest ^{:clients #{:clojure :nrepl}} namespace-name
  (with-repl [r]
    (completes r "(require 'clojure.java.sh" "(require 'clojure.java.shell")))

;; the others complete only the prefix, without looking at the surrounding form
(deftest ^{:clients #{:clojure}} local-binding
  (with-repl [r]
    (completes r "(let [my-long-local 1] my-lo" "(let [my-long-local 1] my-long-local")))

(deftest var-defined-at-the-repl
  (with-repl [r]
    (eval! r "(def zebra-crossing 1)" (str "#'" (user-var "zebra-crossing")))
    (completes r "zebra" "zebra-crossing")))

(deftest var-defined-in-another-namespace
  (with-repl [r]
    (enter! r "(ns my.app)")
    (wait-for r "the new namespace's prompt" #(= "my.app=>" (peek (screen-lines %))))
    (enter! r "(def zebra-crossing 1)")
    (wait-for r "the var" #(= ["#'my.app/zebra-crossing" "my.app=>"]
                              (take-last 2 (screen-lines %))))
    (type! r "zebra")
    (press! r :tab)
    (wait-for r "the completed var" #(= "my.app=> zebra-crossing" (peek (screen-lines %))))))

(deftest ^{:clients #{:clojure :nrepl}} java-method
  (with-repl [r]
    (completes r "(.toUpperC" "(.toUpperCase")))

(deftest ^{:clients #{:clojure :nrepl}} java-static-members
  (with-repl [r]
    (completes r "(Math/flo" "(Math/floor")
    (wait-for r "the other candidates"
              #(and (shows? % "Math/floorDiv") (shows? % "Math/floorMod")))))

(deftest candidates-show-type-and-namespace
  (with-repl [r]
    (type! r "(redu")
    (press! r :tab)
    (wait-for r "an annotated candidate" #(shows? % #"reduce-kv +\(f (clojure|cljs)\.core\)"))))

(deftest repl-command
  (with-repl [r]
    (completes r ":repl/toggle-co" ":repl/toggle-co")
    (wait-for r "both commands"
              #(and (shows? % ":repl/toggle-color") (shows? % ":repl/toggle-completion")))
    (type! r "m")
    (press! r :tab)
    (wait-for r "the whole command" #(editing? % ":repl/toggle-completion"))))

(deftest choosing-from-the-menu
  (with-repl [r]
    (type! r "(redu")
    (press! r :tab)
    (wait-for r "the candidates" #(shows? % "reductions"))
    (press! r :tab)
    (wait-for r "a candidate on the line" #(not (editing? % "(reduc")))
    (press! r :enter)
    (wait-for r "the menu to close" #(string/starts-with? (peek (screen-lines %)) (prompt)))
    (is (some #(editing? r (str "(" %)) ["reduce" "reduced" "reduced?" "reduce-kv" "reductions"])
        (string/join "\n" (screen-lines r)))))
