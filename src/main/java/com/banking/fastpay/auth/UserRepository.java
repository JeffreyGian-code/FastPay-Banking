package com.banking.fastpay.auth;

import org.springframework.data.jpa.repository.JpaRepository;

interface UserRepository extends JpaRepository<User, Long> {
	boolean existsByEmail(String email);
}
