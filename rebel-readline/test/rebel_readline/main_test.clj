(ns rebel-readline.main-test
  (:require
   [clojure.test :refer [deftest is testing]]
   [rebel-readline.core :as core]
   [rebel-readline.clojure.main :as clojure-main]
   [rebel-readline.main :as main]))

(defn with-system-property [k v f]
  (let [old-value (System/getProperty k)]
    (try
      (if (nil? v)
        (System/clearProperty k)
        (System/setProperty k v))
      (f)
      (finally
        (if (nil? old-value)
          (System/clearProperty k)
          (System/setProperty k old-value))))))

(deftest validate-args-test
  (testing "parses command line options"
    (is (= {:completion false}
           (main/validate-args ["--no-completion"]))))
  (testing "parses startup help suppression"
    (is (= {:help-message false}
           (main/validate-args ["--no-help-message"])))))

(deftest help-message-enabled-test
  (testing "defaults to showing the startup help message"
    (with-system-property core/help-message-system-property nil
      #(is (true? (core/help-message-enabled? {})))))
  (testing "can be disabled by config"
    (with-system-property core/help-message-system-property nil
      #(is (false? (core/help-message-enabled? {:help-message false})))))
  (testing "can be disabled by system property"
    (with-system-property core/help-message-system-property "false"
      #(is (false? (core/help-message-enabled? {:help-message true})))))
  (testing "system property can enable the message over config"
    (with-system-property core/help-message-system-property "true"
      #(is (true? (core/help-message-enabled? {:help-message false}))))))

(deftest main-test
  (testing "ignores nREPL -f callback arguments"
    (let [config (atom nil)]
      (with-redefs [clojure-main/main #(reset! config %)]
        (main/-main "127.0.0.1" 7888 {:transport :bencode}))
      (is (= {:rebel-readline/config {}}
             @config)))))
