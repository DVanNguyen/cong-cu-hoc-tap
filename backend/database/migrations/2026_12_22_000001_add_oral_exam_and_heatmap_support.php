<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    public function up(): void
    {
        if (!Schema::hasTable('feynman_sessions')) {
            Schema::create('feynman_sessions', function (Blueprint $table) {
                $table->id();
                $table->foreignId('course_id')->nullable()->constrained('courses')->cascadeOnDelete();
                $table->foreignId('lecture_id')->nullable()->constrained('lectures')->nullOnDelete();
                $table->unsignedBigInteger('vault_slide_id')->nullable();
                $table->string('document_title', 255)->default('Tài liệu học tập');
                $table->longText('document_excerpt')->nullable();
                $table->unsignedTinyInteger('mastery_score')->default(0);
                $table->unsignedSmallInteger('turn_count')->default(1);
                $table->longText('gaps_json')->nullable();
                $table->longText('turns_json')->nullable();
                $table->text('current_socratic_question')->nullable();
                $table->text('current_socratic_hint')->nullable();
                $table->timestamps();

                $table->index(['course_id', 'lecture_id'], 'fs_course_lecture_idx');
            });
        }

        if (Schema::hasTable('course_quiz_questions') && !Schema::hasColumn('course_quiz_questions', 'wrong_count')) {
            Schema::table('course_quiz_questions', function (Blueprint $table) {
                $table->unsignedSmallInteger('wrong_count')->default(0)->after('is_last_correct');
            });

            DB::table('course_quiz_questions')
                ->where('is_last_correct', false)
                ->update(['wrong_count' => 1]);
        }
    }

    public function down(): void
    {
        Schema::dropIfExists('feynman_sessions');

        if (Schema::hasTable('course_quiz_questions') && Schema::hasColumn('course_quiz_questions', 'wrong_count')) {
            Schema::table('course_quiz_questions', function (Blueprint $table) {
                $table->dropColumn('wrong_count');
            });
        }
    }
};
