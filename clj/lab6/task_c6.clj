(ns task-c6)

(def tx-attempts
  "Counts every booking transaction attempt. STM may run the dosync body again on retry."
  (atom 0))

(def tx-commits
  "Counts successful booking transaction commits."
  (atom 0))

;;;an empty route map
;;;it is enough to use either forward or backward part (they correspond to each other including shared reference to number of tickets)
;;;:forward is a map with route start point names as keys and nested map as values
;;;each nested map has route end point names as keys and route descriptor as values
;;;each route descriptor is a map (structure in fact) of the fixed structure where 
;;;:price contains ticket price
;;;and :tickets contains reference to tickets number
;;;:backward has the same structure but start and end points are reverted 
(def empty-map
  {:forward {},
   :backward {}})

(defn route
  "Add a new route (route) to the given route map
   route-map - route map to modify
   from - name (string) of the start point of the route
   to - name (string) of the end poiunt of the route
   price - ticket price
   tickets-num - number of tickets available"
  [route-map from to price tickets-num]
  (let [tickets (ref tickets-num :validator (fn [state] (>= state 0))),     ;reference for the number of tickets 
        orig-source-desc (or (get-in route-map [:forward from]) {}),
        orig-reverse-dest-desc (or (get-in route-map [:backward to]) {}),
        route-desc {:price price,                                            ;route descriptor
                   :tickets tickets},
        source-desc (assoc orig-source-desc to route-desc),
        reverse-dest-desc (assoc orig-reverse-dest-desc from route-desc)]
    (-> route-map
      (assoc-in [:forward from] source-desc)
      (assoc-in [:backward to] reverse-dest-desc))))

(defn tickets-snapshot
  "Reads all ticket refs inside the transaction once, so that the path search
   itself can stay a pure function."
  [route-map]
  (reduce-kv
    (fn [acc source destinations]
      (reduce-kv (fn [acc2 destination desc]
                   (assoc acc2 (:tickets desc) (deref (:tickets desc))))
                 acc
                 destinations))
    {}
    (:forward route-map)))

(defn cheapest-path
  "Pure Dijkstra search over the routes that still have tickets in snapshot.
   Returns a vector of the total price and the path, or nil."
  [route-map snapshot from to]
  (letfn [(neighbors [city]
            (filter (fn [entry]
                      (let [desc (second entry)]
                        (pos? (get snapshot (:tickets desc) 0))))
                    (get-in route-map [:forward city] {})))
          (build-path [previous city]
            (loop [path (list city)
                   current city]
              (if (= current from)
                path
                (let [before (get previous current)]
                  (recur (cons before path) before)))))]
    (loop [distance {from 0}
           previous {}
           visited (hash-set)]
      (let [candidates (remove (fn [city] (contains? visited city))
                               (keys distance))]
        (if (empty? candidates)
          nil
          (let [city (apply min-key (fn [candidate] (get distance candidate))
                            candidates)
                cost (get distance city)]
            (if (= city to)
              [cost (build-path previous city)]
              (let [updated (reduce
                              (fn [acc entry]
                                (let [next-city (first entry)
                                      desc (second entry)
                                      new-cost (+ cost (:price desc))
                                      old-cost (get (first acc) next-city
                                                    Double/POSITIVE_INFINITY)]
                                  (if (< new-cost old-cost)
                                    [(assoc (first acc) next-city new-cost)
                                     (assoc (second acc) next-city city)]
                                    acc)))
                              [distance previous]
                              (neighbors city))]
                (recur (first updated) (second updated) (conj visited city))))))))))

(defn book-tickets
  "Tries to book tickets and decrement appropriate references in route-map atomically
   returns map with either :price (for the whole route) and :path (a list of destination names) keys 
          or with :error key that indicates that booking is impossible due to lack of tickets"
  [route-map from to]
  (if (= from to)
    {:path (list), :price 0}
    (let [result
          (dosync
            (swap! tx-attempts inc)
            (let [snapshot (tickets-snapshot route-map)
                  found (cheapest-path route-map snapshot from to)]
              (if found
                (let [path (second found)
                      segments (map vector path (rest path))
                      descriptors (map (fn [segment]
                                         (get-in route-map [:forward (first segment)
                                                                    (second segment)]))
                                       segments)
                      total (reduce + 0 (map (fn [desc] (:price desc)) descriptors))]
                  (doseq [desc descriptors]
                    (alter (:tickets desc) dec))
                  {:path path, :price total})
                {:error "No route with available tickets"})))]
      (swap! tx-commits inc)
      result)))
  
;;;cities
(defn make-spec1 []
  (-> empty-map
      (route "City1" "Capital"    200 5)
      (route "Capital" "City1"    250 5)
      (route "City2" "Capital"    200 5)
      (route "Capital" "City2"    250 5)
      (route "City3" "Capital"    300 3)
      (route "Capital" "City3"    400 3)
      (route "City1" "Town1_X"    50 2)
      (route "Town1_X" "City1"    150 2)
      (route "Town1_X" "TownX_2"  50 2)
      (route "TownX_2" "Town1_X"  150 2)
      (route "Town1_X" "TownX_2"  50 2)
      (route "TownX_2" "City2"    50 3)
      (route "City2" "TownX_2"    150 3)
      (route "City2" "Town2_3"    50 2)
      (route "Town2_3" "City2"    150 2)
      (route "Town2_3" "City3"    50 3)
      (route "City3" "Town2_3"    150 2)))

(def spec1 (make-spec1))

(defn booking-future [route-map from to init-delay loop-delay]
  (future 
    (Thread/sleep init-delay) 
    (loop [bookings []]
      (Thread/sleep loop-delay)
      (let [booking (book-tickets route-map from to)]
        (if (booking :error)
          bookings
          (recur (conj bookings booking)))))))

(defn print-bookings [name ft]
  (println (str name ":") (count ft) "bookings")
  (doseq [booking ft]
    (println "price:" (booking :price) "path:" (booking :path) )))

(defn run []
  ;;try to tune timeouts in order to all the customers gain at least one booking 
  (reset! tx-attempts 0)
  (reset! tx-commits 0)
  (let [route-map (make-spec1)
        f1 (booking-future route-map "City1" "City3" 0 1)
        f2 (booking-future route-map "City1" "City3" 0 1)
        f3 (booking-future route-map "City1" "City2" 0 1)
        f4 (booking-future route-map "City2" "City3" 0 1)
        f5 (booking-future route-map "City2" "City3" 0 1)
        f6 (booking-future route-map "City3" "City1" 0 1)]
    (print-bookings "City1->City3 (1)" (deref f1))
    (print-bookings "City1->City3 (2)" (deref f2))
    (print-bookings "City1->City2" (deref f3))
    (print-bookings "City2->City3 (1)" (deref f4))
    (print-bookings "City2->City3 (2)" (deref f5))
    (print-bookings "City3->City1" (deref f6))
    (println "Transaction attempts:" (deref tx-attempts))
    (println "Transaction commits:" (deref tx-commits))
    (println "Transaction restarts:" (- (deref tx-attempts) (deref tx-commits)))))
