-- Optimistic lock: Hibernate adds "AND version = ?" to every UPDATE of a delivery, so two changes of the same
-- delivery at the same time (payment.paid from Kafka and a cancel from REST) cannot both win; the second gets 0 rows.
ALTER TABLE deliveries ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
